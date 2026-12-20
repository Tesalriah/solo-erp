package com.soloerp.pos.sales.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.soloerp.pos.integration.ErpReturnClient.Result;
import com.soloerp.pos.sales.dto.PosReturn;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class PosReturnRepository {
    private static final String SELECT = """
            SELECT r.id,r.sales_id,s.store_id,s.external_transaction_id,r.return_reference,r.erp_return_reference,
                r.erp_location_code,r.status,r.requested_at,r.submission_failure,r.refunded_amount,r.refund_integration_status
            FROM sales_return r JOIN sales s ON s.id=r.sales_id
            """;
    private final JdbcClient jdbc;

    PosReturnRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Row> byKey(long store, String key) {
        return jdbc.sql(SELECT + """
                JOIN sale_return_request_key k ON k.return_id=r.id
                WHERE k.store_id=:store AND s.store_id=:store AND k.request_key=:key
                """).param("store", store).param("key", key).query(PosReturnRepository::row).optional();
    }

    public Optional<Row> byReference(String reference) {
        return jdbc.sql(SELECT + " WHERE r.return_reference=:reference").param("reference", reference)
                .query(PosReturnRepository::row).optional();
    }

    public Optional<Row> detail(long store, long sale, long id, boolean lock) {
        return jdbc.sql(SELECT + " WHERE s.store_id=:store AND s.id=:sale AND r.id=:id" + (lock ? " FOR UPDATE OF r" : ""))
                .param("store", store).param("sale", sale).param("id", id).query(PosReturnRepository::row).optional();
    }

    public List<Row> list(long store, long sale, String reference, int page, int size) {
        return jdbc.sql(SELECT + """
                WHERE s.store_id=:store AND s.id=:sale AND (:reference IS NULL OR r.return_reference=:reference)
                ORDER BY r.requested_at DESC,r.id DESC LIMIT :limit OFFSET :offset
                """).param("store", store).param("sale", sale).param("reference", reference, java.sql.Types.VARCHAR)
                .param("limit", size + 1).param("offset", (long) page * size).query(PosReturnRepository::row).list();
    }

    public List<Original> originalItems(long sale) {
        return jdbc.sql("SELECT id,external_item_id,quantity,paid_amount FROM sales_item WHERE sales_id=:sale")
                .param("sale", sale).query((row, index) -> new Original(row.getLong(1), row.getString(2), row.getInt(3), row.getBigDecimal(4))).list();
    }

    public long add(long sale, String reference, String location, Instant now) {
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO sales_return (sales_id,return_reference,status,requested_at,erp_location_code)
                VALUES (:sale,:reference,'REQUESTED',:time,:location)
                """).param("sale", sale).param("reference", reference).param("time", LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                .param("location", location).update(key, "id");
        return key.getKey().longValue();
    }

    public void addLine(long id, long saleItem, int quantity) {
        jdbc.sql("""
                INSERT INTO sales_return_item (sales_return_id,sales_item_id,requested_quantity)
                VALUES (:id,:item,:quantity)
                """).param("id", id).param("item", saleItem).param("quantity", quantity).update();
    }

    public void register(long store, String key, long id) {
        jdbc.sql("""
                INSERT INTO sale_return_request_key (store_id,request_key,return_id) VALUES (:store,:key,:id)
                """).param("store", store).param("key", key).param("id", id).update();
    }

    public void reject(long id, String reason) {
        jdbc.sql("""
                UPDATE sales_return SET status='REJECTED',submission_failure=:reason
                WHERE id=:id AND erp_return_reference IS NULL
                """).param("id", id).param("reason", reason).update();
    }

    public List<Row> dueForRefundCheck() {
        return jdbc.sql(SELECT + """
                WHERE r.status IN ('REQUESTED','INSPECTED','REFUND_PENDING') AND r.erp_return_reference IS NOT NULL
                    AND r.erp_location_code IS NOT NULL AND r.refund_integration_status IS NULL
                    AND (r.refund_next_check_at IS NULL OR r.refund_next_check_at<=UTC_TIMESTAMP(6))
                ORDER BY r.refund_next_check_at,r.id LIMIT 20
                """).query(PosReturnRepository::row).list();
    }

    // 자동 조회는 DB에 다음 확인 시각을 남겨 재시작 후에도 같은 반품을 처리한다.
    public boolean claimRefundCheck(long id) {
        return jdbc.sql("""
                UPDATE sales_return SET refund_next_check_at=UTC_TIMESTAMP(6)+INTERVAL 30 SECOND
                WHERE id=:id AND status IN ('REQUESTED','INSPECTED','REFUND_PENDING')
                    AND refund_integration_status IS NULL
                    AND (refund_next_check_at IS NULL OR refund_next_check_at<=UTC_TIMESTAMP(6))
                """).param("id", id).update() == 1;
    }

    public void refundIntegration(long id, String state) {
        jdbc.sql("UPDATE sales_return SET refund_integration_status=:state WHERE id=:id")
                .param("id", id).param("state", state).update();
    }

    public void finishRefund(long id, BigDecimal total) {
        jdbc.sql("""
                UPDATE sales_return SET refund_integration_status='SUCCEEDED',status='REFUNDED',
                    refunded_amount=GREATEST(refunded_amount,:total)
                WHERE id=:id AND status IN ('INSPECTED','REFUND_PENDING','REFUNDED')
                """).param("id", id).param("total", total).update();
    }

    public void synchronize(long id, Result remote, BigDecimal issued, Map<String, BigDecimal> refundedItems) {
        jdbc.sql("""
                UPDATE sales_return SET status=:status, erp_return_reference=:reference, inspected_at=:inspected,
                    refunded_amount=:issued, submission_failure=NULL WHERE id=:id
                """).param("id", id).param("status", remote.status()).param("reference", remote.returnId())
                .param("inspected", remote.inspectedAt() == null ? null : LocalDateTime.ofInstant(remote.inspectedAt(), ZoneOffset.UTC),
                        java.sql.Types.TIMESTAMP).param("issued", issued).update();
        for (var line : remote.items()) {
            jdbc.sql("""
                    UPDATE sales_return_item i JOIN sales_item s ON s.id=i.sales_item_id
                    SET i.normal_quantity=:normal,i.defective_quantity=:defective,
                        i.erp_refunded_amount=COALESCE(:refunded,i.erp_refunded_amount)
                    WHERE i.sales_return_id=:id AND s.external_item_id=:item
                    """).param("id", id).param("item", line.externalItemId())
                    .param("normal", line.normalQuantity()).param("defective", line.defectiveQuantity())
                    .param("refunded", refundedItems.get(line.externalItemId().toUpperCase(Locale.ROOT)),
                            java.sql.Types.DECIMAL).update();
        }
    }

    public List<PosReturn> views(List<Row> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        var lines = jdbc.sql("""
                SELECT i.sales_return_id,s.external_item_id,i.requested_quantity,i.normal_quantity,i.defective_quantity
                FROM sales_return_item i JOIN sales_item s ON s.id=i.sales_item_id
                WHERE i.sales_return_id IN (:ids) ORDER BY s.external_item_id
                """).param("ids", rows.stream().map(Row::id).toList()).query((row, n) -> new Item(row.getLong(1),
                        new PosReturn.Line(row.getString(2), row.getInt(3), row.getInt(4), row.getInt(5))))
                .list().stream().collect(Collectors.groupingBy(Item::id, Collectors.mapping(Item::line, Collectors.toList())));
        return rows.stream().map(row -> new PosReturn(Long.toString(row.id()), row.reference(), row.status(), row.requestedAt(),
                lines.getOrDefault(row.id(), List.of()), refundStatus(row), row.returned().toPlainString(),
                row.refundIntegration())).toList();
    }

    private static String refundStatus(Row row) {
        if ("REFUNDED".equals(row.status())) {
            return "SUCCEEDED";
        }
        return "REFUND_PENDING".equals(row.status()) || "PENDING".equals(row.refundIntegration())
                || "RETRY_PENDING".equals(row.refundIntegration()) ? "PENDING" : null;
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        return new Row(row.getLong("id"), row.getLong("sales_id"), row.getLong("store_id"), row.getString("external_transaction_id"),
                row.getString("return_reference"), row.getString("erp_return_reference"), row.getString("erp_location_code"),
                row.getString("status"), row.getObject("requested_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                row.getString("submission_failure"), row.getBigDecimal("refunded_amount"), row.getString("refund_integration_status"));
    }

    public record Row(long id, long saleId, long storeId, String transaction, String reference, String erpReference,
                      String erpLocation, String status, Instant requestedAt, String submissionFailure, BigDecimal returned,
                      String refundIntegration) {
    }

    public record Original(long id, String reference, int quantity, BigDecimal paid) {
    }

    private record Item(long id, PosReturn.Line line) {
    }
}
