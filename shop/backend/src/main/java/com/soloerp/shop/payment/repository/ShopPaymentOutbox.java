package com.soloerp.shop.payment.repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.sql.Types;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.soloerp.shop.integration.ShopErpSales.Confirmation;
import com.soloerp.shop.integration.ShopErpReturns.RefundSubmission;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class ShopPaymentOutbox {
    private static final List<String> CLAIMABLE = List.of("PENDING", "PROCESSING", "RETRY_PENDING");
    private static final List<String> TYPES = Arrays.stream(Type.values()).map(Enum::name).toList();
    private static final String READY = """
            AND NOT EXISTS (SELECT 1 FROM integration_outbox prerequisite
                WHERE prerequisite.event_id=job.depends_on_event_id
                    AND prerequisite.status IN ('PENDING','PROCESSING','RETRY_PENDING'))
            """;
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ShopPaymentOutbox(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void add(String key, Type type, Payload payload) {
        add(key, type, payload, null);
    }

    public void add(String key, Type type, Payload payload, String dependency) {
        jdbc.sql("""
                INSERT INTO integration_outbox(event_id,external_transaction_id,event_type,payload,status,created_at,depends_on_event_id)
                VALUES(:key,:transaction,:type,:payload,'PENDING',UTC_TIMESTAMP(6),:dependency)
                """).param("key", key).param("transaction", payload.externalTransactionId())
                .param("type", type.name()).param("payload", json.writeValueAsString(payload))
                .param("dependency", dependency, Types.VARCHAR).update();
    }

    public Optional<String> status(String key) {
        return jdbc.sql("SELECT status FROM integration_outbox WHERE event_id=:key")
                .param("key", key).query(String.class).optional();
    }

    public List<String> due() {
        return jdbc.sql("""
                SELECT event_id FROM integration_outbox job WHERE event_type IN (:types)
                    AND status IN (:states) AND (next_attempt_at IS NULL OR next_attempt_at <= UTC_TIMESTAMP(6))
                """ + READY + " ORDER BY COALESCE(next_attempt_at,created_at),id LIMIT 20")
                .param("types", TYPES).param("states", CLAIMABLE).query(String.class).list();
    }

    // 만료된 작업을 재개할 수 있게 처리권에 기한을 두고 이전 작업의 완료 갱신을 차단한다.
    public Optional<Work> claim(String key) {
        var row = jdbc.sql("""
                SELECT event_type,payload,status,attempt_count,depends_on_event_id FROM integration_outbox job
                WHERE event_id=:key AND event_type IN (:types) AND status IN (:states)
                    AND (next_attempt_at IS NULL OR next_attempt_at <= UTC_TIMESTAMP(6))
                """ + READY + " FOR UPDATE").param("key", key)
                .param("types", TYPES).param("states", CLAIMABLE).query((r, i) -> new Entry(
                Type.valueOf(r.getString(1)), json.readValue(r.getString(2), Payload.class), r.getString(3), r.getInt(4), r.getString(5))).optional();
        return row.map(entry -> {
            var lease = Instant.now().plusSeconds(45).truncatedTo(ChronoUnit.MICROS);
            jdbc.sql("UPDATE integration_outbox SET status='PROCESSING',next_attempt_at=:lease WHERE event_id=:key")
                    .param("lease", LocalDateTime.ofInstant(lease, ZoneOffset.UTC)).param("key", key).update();
            return new Work(key, entry.type(), entry.payload(), entry.attempts(), lease, !"PENDING".equals(entry.state()), entry.dependency());
        });
    }

    public boolean finish(Work work, String state, Instant next, String error) {
        return jdbc.sql("""
                UPDATE integration_outbox SET status=:state,attempt_count=:attempts,next_attempt_at=:next,last_error_code=:error
                WHERE event_id=:key AND status='PROCESSING' AND next_attempt_at=:lease
                """).param("state", state).param("attempts", work.attempts() + 1)
                .param("next", next == null ? null : LocalDateTime.ofInstant(next, ZoneOffset.UTC)).param("error", error)
                .param("key", work.key()).param("lease", LocalDateTime.ofInstant(work.lease(), ZoneOffset.UTC)).update() == 1;
    }

    public static String confirmationKey(long order) {
        return "shop-sale-confirm-" + order;
    }

    public static String refundKey(long payment) {
        return "shop-expired-refund-" + payment;
    }

    public static String cancellationKey(long order) {
        return "shop-order-cancel-" + order;
    }

    public static String cancellationRefundKey(long payment) {
        return "shop-cancel-refund-" + payment;
    }

    public enum Type { SALE_CONFIRM, EXPIRED_REFUND, ORDER_CANCEL, CANCEL_REFUND, RETURN_REFUND }

    public record Payload(long order, long payment, Confirmation confirmation, Cancellation cancellation,
                          ReturnRefund returnRefund) {
        public Payload(long order, long payment, Confirmation confirmation) {
            this(order, payment, confirmation, null, null);
        }

        public Payload(long order, long payment, Confirmation confirmation, Cancellation cancellation) {
            this(order, payment, confirmation, cancellation, null);
        }

        String externalTransactionId() {
            if (returnRefund != null) {
                return returnRefund.transaction();
            }
            return cancellation == null ? confirmation.externalTransactionId() : cancellation.transaction();
        }
    }

    public record ReturnRefund(long id, String erpReturn, String transaction, BigDecimal completedTotal,
                               RefundSubmission submission) {
    }

    public record Cancellation(String transaction, String reservation, String location) {
    }

    public record Work(String key, Type type, Payload payload, int attempts, Instant lease, boolean recover,
                       String dependency) {
    }

    private record Entry(Type type, Payload payload, String state, int attempts, String dependency) {
    }
}