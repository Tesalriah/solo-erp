package com.soloerp.shop.returns.repository;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.soloerp.shop.integration.ShopErpReturns.Result;
import com.soloerp.shop.returns.dto.ShopReturn;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopReturnRepository {
    private static final String BASE = """
            SELECT r.id,r.order_id,r.return_reference,r.erp_return_reference,r.status,r.requested_at,
                   COALESCE(r.client_return_id,r.return_reference) AS client_reference,
                   COALESCE(r.warehouse_code,o.warehouse_code) AS warehouse_code,
                   o.external_transaction_id,r.submission_failure,r.refunded_amount,r.refund_integration_status,o.member_id
            FROM order_return r JOIN orders o ON o.id=r.order_id
            """;
    private final JdbcClient jdbc;

    ShopReturnRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Row> byKey(long member, String key) {
        return jdbc.sql(BASE + """
                JOIN shop_return_request_key k ON k.order_return_id=r.id AND k.member_id=o.member_id
                WHERE k.member_id=:member AND k.request_key=:key
                """).param("member", member).param("key", key.getBytes(StandardCharsets.UTF_8))
                .query(ShopReturnRepository::map).optional();
    }

    public Optional<Row> byClient(long member, long order, String client) {
        return jdbc.sql(BASE + """
                WHERE o.member_id=:member AND r.order_id=:order AND
                    (r.client_return_id=:client OR (r.client_return_id IS NULL AND BINARY r.return_reference=:client))
                """).param("member", member).param("order", order).param("client", client)
                .query(ShopReturnRepository::map).optional();
    }

    public Optional<Row> detail(long member, long order, long id, boolean lock) {
        return jdbc.sql(BASE + " WHERE o.member_id=:member AND r.order_id=:order AND r.id=:id" + (lock ? " FOR UPDATE" : ""))
                .param("member", member).param("order", order).param("id", id).query(ShopReturnRepository::map).optional();
    }

    public List<Row> list(long member, long order, String client, int page, int size) {
        return jdbc.sql(BASE + """
                WHERE o.member_id=:member AND r.order_id=:order AND
                    (:client IS NULL OR r.client_return_id=:client
                        OR (r.client_return_id IS NULL AND BINARY r.return_reference=:client))
                ORDER BY r.requested_at DESC,r.id DESC LIMIT :limit OFFSET :offset
                """).param("member", member).param("order", order).param("client", client, Types.VARCHAR)
                .param("limit", size + 1).param("offset", (long) page * size).query(ShopReturnRepository::map).list();
    }

    public List<Original> originals(long order) {
        return jdbc.sql("SELECT id,external_item_id,quantity,paid_amount FROM order_item WHERE order_id=:order")
                .param("order", order).query((r, i) -> new Original(r.getLong(1), r.getString(2), r.getInt(3),
                        r.getBigDecimal(4))).list();
    }

    // 원 주문을 잠근 상태에서 최초 요청·품목과 고객의 멱등 키를 하나의 트랜잭션에 기록한다.
    public void add(long order, String reference, String client, String location, Instant received) {
        jdbc.sql("""
                INSERT INTO order_return(order_id,return_reference,client_return_id,warehouse_code,status,requested_at)
                VALUES(:order,:reference,:client,:location,'REQUESTED',:time)
                """).param("order", order).param("reference", reference).param("client", client).param("location", location)
                .param("time", utc(received)).update();
    }

    public void addLine(long id, long original, int quantity) {
        jdbc.sql("""
                INSERT INTO order_return_item(order_return_id,order_item_id,requested_quantity)
                VALUES(:id,:original,:quantity)
                """).param("id", id).param("original", original).param("quantity", quantity).update();
    }

    public void bind(long member, String key, long id) {
        jdbc.sql("""
                INSERT INTO shop_return_request_key(member_id,request_key,order_return_id) VALUES(:member,:key,:id)
                """).param("member", member).param("key", key.getBytes(StandardCharsets.UTF_8)).param("id", id).update();
    }

    public List<StoredLine> lines(List<Long> ids) {
        return jdbc.sql("""
                SELECT r.order_return_id,o.external_item_id,r.requested_quantity,r.normal_quantity,r.defective_quantity
                FROM order_return_item r JOIN order_item o ON o.id=r.order_item_id
                WHERE r.order_return_id IN (:ids) ORDER BY o.external_item_id
                """).param("ids", ids).query((r, i) -> new StoredLine(r.getLong(1),
                new ShopReturn.Line(r.getString(2), r.getInt(3), r.getInt(4), r.getInt(5)))).list();
    }

    public void reject(long id, String problem) {
        jdbc.sql("""
                UPDATE order_return SET status='REJECTED',submission_failure=:problem
                WHERE id=:id AND erp_return_reference IS NULL AND submission_failure IS NULL
                """).param("id", id).param("problem", problem).update();
    }

    public List<Row> dueForRefundCheck() {
        return jdbc.sql(BASE + """
                WHERE r.status IN ('REQUESTED','INSPECTED','REFUND_PENDING') AND r.erp_return_reference IS NOT NULL
                    AND r.refund_integration_status IS NULL
                    AND (r.refund_next_check_at IS NULL OR r.refund_next_check_at<=UTC_TIMESTAMP(6))
                ORDER BY r.refund_next_check_at,r.id LIMIT 20
                """).query(ShopReturnRepository::map).list();
    }

    // 서버가 재시작해도 같은 반품을 계속 확인할 수 있도록 다음 조회 시각을 DB에 저장한다.
    public boolean claimRefundCheck(long id) {
        return jdbc.sql("""
                UPDATE order_return SET refund_next_check_at=UTC_TIMESTAMP(6)+INTERVAL 30 SECOND
                WHERE id=:id AND status IN ('REQUESTED','INSPECTED','REFUND_PENDING')
                    AND refund_integration_status IS NULL
                    AND (refund_next_check_at IS NULL OR refund_next_check_at<=UTC_TIMESTAMP(6))
                """).param("id", id).update() == 1;
    }

    public void refundIntegration(long id, String state) {
        jdbc.sql("UPDATE order_return SET refund_integration_status=:state WHERE id=:id")
                .param("id", id).param("state", state).update();
    }

    public void finishRefund(long id, BigDecimal total) {
        jdbc.sql("""
                UPDATE order_return SET refund_integration_status='SUCCEEDED',status='REFUNDED',
                    refunded_amount=GREATEST(refunded_amount,:total)
                WHERE id=:id AND status IN ('INSPECTED','REFUND_PENDING','REFUNDED')
                """).param("id", id).param("total", total).update();
    }

    public void synchronize(long id, Result result, BigDecimal amount, Map<String, BigDecimal> refundedItems) {
        jdbc.sql("""
                UPDATE order_return SET erp_return_reference=:reference,status=:state,inspected_at=:inspected,refunded_amount=:amount
                WHERE id=:id
                """).param("reference", result.returnId()).param("state", result.status())
                .param("inspected", result.inspectedAt() == null ? null : utc(result.inspectedAt()), Types.TIMESTAMP)
                .param("amount", amount).param("id", id).update();
        for (var line : result.items()) {
            jdbc.sql("""
                    UPDATE order_return_item r JOIN order_item o ON o.id=r.order_item_id
                    SET r.normal_quantity=:normal,r.defective_quantity=:defective,
                        r.erp_refunded_amount=COALESCE(:refunded,r.erp_refunded_amount)
                    WHERE r.order_return_id=:id AND o.external_item_id=:item
                    """).param("id", id).param("item", line.externalItemId())
                    .param("normal", line.normalQuantity()).param("defective", line.defectiveQuantity())
                    .param("refunded", refundedItems.get(line.externalItemId().toUpperCase(Locale.ROOT)), Types.DECIMAL).update();
        }
    }

    private static Row map(ResultSet r, int index) throws SQLException {
        return new Row(r.getLong("id"), r.getLong("order_id"), r.getString("return_reference"),
                r.getString("client_reference"), r.getString("erp_return_reference"), r.getString("status"),
                r.getObject("requested_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), r.getString("warehouse_code"),
                r.getString("external_transaction_id"), r.getString("submission_failure"), r.getBigDecimal("refunded_amount"),
                r.getString("refund_integration_status"), r.getLong("member_id"));
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    public record Row(long id, long order, String reference, String client, String erpReference, String status,
                      Instant received, String warehouse, String transaction, String failure, BigDecimal refunded,
                      String refundIntegration, long member) {
        public ShopReturn view(List<ShopReturn.Line> items) {
            String refundStatus = switch (status) {
                case "REFUND_PENDING" -> "PENDING";
                case "REFUNDED" -> "SUCCEEDED";
                default -> null;
            };
            if (refundStatus == null && ("PENDING".equals(refundIntegration) || "RETRY_PENDING".equals(refundIntegration))) {
                refundStatus = "PENDING";
            }
            return new ShopReturn(Long.toString(id), client, status, received, items, refundStatus, refunded.toPlainString(),
                    refundIntegration);
        }
    }

    public record Original(long id, String externalItemId, int quantity, BigDecimal paid) {
    }

    public record StoredLine(long id, ShopReturn.Line line) {
    }
}
