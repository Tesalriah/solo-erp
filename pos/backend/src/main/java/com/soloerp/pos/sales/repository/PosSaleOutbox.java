package com.soloerp.pos.sales.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.soloerp.pos.integration.ErpSaleClient.Confirm;
import com.soloerp.pos.integration.ErpReturnClient.RefundSubmission;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class PosSaleOutbox {
    private static final List<String> OPEN_STATES = Arrays.stream(OpenState.values()).map(Enum::name).toList();

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    PosSaleOutbox(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void add(long saleId, Confirm confirmation) {
        jdbc.sql("""
                INSERT INTO integration_outbox (event_id, external_transaction_id, event_type, payload, status, created_at)
                VALUES (:key, :transaction, 'SALE_CONFIRM', :payload, 'PENDING', UTC_TIMESTAMP(6))
                """).param("key", key(saleId)).param("transaction", confirmation.externalTransactionId())
                .param("payload", json.writeValueAsString(new Payload(saleId, confirmation, null))).update();
    }

    public void addRefund(long saleId, String key, ReturnRefund refund) {
        jdbc.sql("""
                INSERT INTO integration_outbox (event_id,external_transaction_id,event_type,payload,status,created_at)
                VALUES (:key,:transaction,'RETURN_REFUND',:payload,'PENDING',UTC_TIMESTAMP(6))
                """).param("key", key).param("transaction", refund.transaction())
                .param("payload", json.writeValueAsString(new Payload(saleId, null, refund))).update();
    }

    public List<String> due() {
        return jdbc.sql("""
                SELECT event_id FROM integration_outbox WHERE event_type IN ('SALE_CONFIRM','RETURN_REFUND')
                    AND (status = 'PENDING' OR (status IN ('PROCESSING', 'RETRY_PENDING') AND next_attempt_at <= UTC_TIMESTAMP(6)))
                ORDER BY COALESCE(next_attempt_at, created_at), id LIMIT 20
                """).query(String.class).list();
    }

    // 판매 전송의 미완료 상태만 한 쿼리에서 집계하고 완료 건과 다른 업무 이벤트는 제외한다.
    public Map<OpenState, Long> openCounts() {
        var counts = new EnumMap<OpenState, Long>(OpenState.class);
        jdbc.sql("""
                SELECT status, COUNT(*) AS total FROM integration_outbox
                WHERE event_type = 'SALE_CONFIRM' AND status IN (:states)
                GROUP BY status
                """).param("states", OPEN_STATES)
                .query((row, index) -> new OpenCount(OpenState.valueOf(row.getString("status")), row.getLong("total")))
                .list().forEach(row -> counts.put(row.state(), row.total()));
        return counts;
    }


    // 작업자 종료로 임대가 끝난 경우에도 같은 이벤트를 조회부터 재개한다.
    public Optional<Work> claim(String key) {
        var entry = jdbc.sql("""
                SELECT payload, status, attempt_count,
                    (next_attempt_at IS NULL OR next_attempt_at <= UTC_TIMESTAMP(6)) AS available
                FROM integration_outbox WHERE event_id = :key AND event_type IN ('SALE_CONFIRM','RETURN_REFUND') FOR UPDATE
                """).param("key", key).query((row, index) -> new Entry(
                        json.readValue(row.getString(1), Payload.class), row.getString(2),
                        row.getInt(3), row.getBoolean(4))).optional();
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        var current = entry.get();
        if (!current.available() || !List.of("PENDING", "PROCESSING", "RETRY_PENDING").contains(current.status())) {
            return Optional.empty();
        }
        var lease = LocalDateTime.now(ZoneOffset.UTC).plusSeconds(45).withNano(0);
        jdbc.sql("""
                UPDATE integration_outbox SET status = 'PROCESSING', next_attempt_at = :lease WHERE event_id = :key
                """).param("key", key).param("lease", lease).update();
        return Optional.of(new Work(key, current.payload(), current.attempts(), lease, !"PENDING".equals(current.status())));
    }

    public void succeed(Work work, Instant confirmedAt) {
        if (finish(work, "SUCCEEDED", work.attempts() + 1, null, null)) {
            jdbc.sql("""
                    UPDATE sales SET status = 'COMPLETED', integration_status = 'SUCCEEDED', completed_at = :confirmedAt
                    WHERE id = :saleId AND status = 'PENDING_ERP'
                    """).param("saleId", work.payload().saleId())
                    .param("confirmedAt", LocalDateTime.ofInstant(confirmedAt, ZoneOffset.UTC)).update();
        }
    }

    public boolean succeedRefund(Work work) {
        return finish(work, "SUCCEEDED", work.attempts() + 1, null, null);
    }

    public void fail(Work work, String error, Integer delay) {
        String state = delay == null ? "REQUIRES_REVIEW" : "RETRY_PENDING";
        var retryAt = delay == null ? null : LocalDateTime.now(ZoneOffset.UTC).plusSeconds(delay);
        if (finish(work, state, work.attempts() + 1, retryAt, error)) {
            if (work.payload().refund() != null) {
                jdbc.sql("UPDATE sales_return SET refund_integration_status=:state WHERE id=:id")
                        .param("state", state).param("id", work.payload().refund().id()).update();
            } else {
                jdbc.sql("UPDATE sales SET integration_status = :state WHERE id = :saleId AND status = 'PENDING_ERP'")
                        .param("state", state).param("saleId", work.payload().saleId()).update();
            }
        }
    }

    private boolean finish(Work work, String state, int attempts, LocalDateTime next, String error) {
        return jdbc.sql("""
                UPDATE integration_outbox SET status = :state, attempt_count = :attempts,
                    next_attempt_at = :next, last_error_code = :error
                WHERE event_id = :key AND status = 'PROCESSING' AND next_attempt_at = :lease
                """).param("state", state).param("attempts", attempts).param("next", next, java.sql.Types.TIMESTAMP)
                .param("error", error, java.sql.Types.VARCHAR).param("key", work.key()).param("lease", work.lease()).update() == 1;
    }

    public static String key(long saleId) {
        return "pos-sale-confirm-" + saleId;
    }

    public record Payload(long saleId, Confirm confirmation, ReturnRefund refund) {
    }

    public record ReturnRefund(long id, long storeId, String erpReturn, String transaction, BigDecimal completedTotal,
                               RefundSubmission submission) {
    }

    public record Work(String key, Payload payload, int attempts, LocalDateTime lease, boolean recover) {
    }

    public enum OpenState {
        PENDING, PROCESSING, RETRY_PENDING, REQUIRES_REVIEW
    }

    private record OpenCount(OpenState state, long total) {
    }

    private record Entry(Payload payload, String status, int attempts, boolean available) {
    }
}
