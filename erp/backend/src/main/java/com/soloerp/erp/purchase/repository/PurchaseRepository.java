package com.soloerp.erp.purchase.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.purchase.dto.PurchaseCreate;
import com.soloerp.erp.purchase.dto.PurchaseOrder;
import com.soloerp.erp.purchase.dto.PurchaseOrder.Item;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PurchaseRepository {
    private static final String PURCHASE = """
            SELECT id,order_number,supplier_id,status,requested_by_employee_id,approved_by_employee_id,
                   requested_at,request_hash
            FROM purchase_order
            """;
    private final JdbcClient jdbc;

    PurchaseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Draft(long id, String code, long supplierId, String status, long requestedBy,
                        Long approvedBy, Instant createdAt, String hash) {
        public PurchaseOrder response(List<Item> items) {
            return new PurchaseOrder(code, Long.toString(supplierId), status, Long.toString(requestedBy),
                    approvedBy == null ? null : approvedBy.toString(), createdAt, items);
        }
    }

    public record Variant(long id, String sku) {
    }

    public record Line(long purchaseId, Item item) {
    }

    // 초안이 커밋될 때까지 검증한 활성 거래처와 SKU가 비활성화되지 않게 한다.
    public boolean activeSupplier(long supplierId) {
        return jdbc.sql("SELECT id FROM supplier WHERE id=:id AND active=true FOR SHARE")
                .param("id", supplierId).query(Long.class).optional().isPresent();
    }

    public List<Variant> activeVariants(List<String> codes) {
        return jdbc.sql("""
                SELECT v.id,v.sku_code FROM product_variant v JOIN product p ON p.id=v.product_id
                WHERE v.sku_code IN (:codes) AND v.active=true AND p.active=true
                ORDER BY v.id FOR SHARE
                """).param("codes", codes).query((row, index) -> new Variant(row.getLong("id"), row.getString("sku_code"))).list();
    }

    // 직원과 발주 요청 ID의 유일 키에서 서로 다른 멱등 키로 들어온 재송신도 조정한다.
    public void tryCreate(String code, String request, String hash, long supplierId, long employee) {
        jdbc.sql("""
                INSERT INTO purchase_order (order_number,purchase_request_id,request_hash,supplier_id,status,requested_at,
                                            requested_by_employee_id)
                VALUES (:code,:request,:hash,:supplier,'DRAFT',UTC_TIMESTAMP(6),:employee)
                ON DUPLICATE KEY UPDATE id=id
                """).param("code", code).param("request", request).param("hash", hash)
                .param("supplier", supplierId).param("employee", employee).update();
    }

    public Optional<Draft> byRequest(long employee, String request) {
        return jdbc.sql(PURCHASE + " WHERE requested_by_employee_id=:employee AND purchase_request_id=:request")
                .param("employee", employee).param("request", request).query(PurchaseRepository::draft).optional();
    }

    public Optional<Draft> byCode(String code) {
        return jdbc.sql(PURCHASE + " WHERE order_number=:code").param("code", code).query(PurchaseRepository::draft).optional();
    }

    // 초안 편집과 모든 상태 전이는 같은 발주 헤더 행의 잠금으로 순서를 맞춘다.
    public Optional<Draft> lockByCode(String code) {
        return jdbc.sql(PURCHASE + " WHERE order_number=:code FOR UPDATE")
                .param("code", code).query(PurchaseRepository::draft).optional();
    }

    public void changeSupplier(long id, long supplierId) {
        jdbc.sql("UPDATE purchase_order SET supplier_id=:supplier WHERE id=:id")
                .param("id", id).param("supplier", supplierId).update();
    }

    public void clearDraftLines(long id) {
        jdbc.sql("DELETE FROM purchase_order_item WHERE purchase_order_id=:purchase").param("purchase", id).update();
    }

    public void changeStatus(long id, String status) {
        jdbc.sql("UPDATE purchase_order SET status=:status WHERE id=:id")
                .param("id", id).param("status", status).update();
    }

    public void decide(long id, boolean approved, long employee, String reason) {
        jdbc.sql("""
                UPDATE purchase_order
                SET status=:status,approved_by_employee_id=:employee,
                    approved_at=CASE WHEN :approved THEN UTC_TIMESTAMP(6) ELSE NULL END,decision_reason=:reason
                WHERE id=:id
                """).param("id", id).param("status", approved ? "APPROVED" : "REJECTED")
                .param("employee", approved ? employee : null).param("approved", approved).param("reason", reason).update();
    }

    public record ReceiptTarget(long itemId, long variantId) {
    }

    // 같은 SKU 순서로 재고를 잠그면 서로 다른 발주가 겹쳐도 역순 갱신을 피할 수 있다.
    public List<ReceiptTarget> receiptTargets(long orderId, List<Long> itemIds) {
        return jdbc.sql("""
                SELECT id,product_variant_id FROM purchase_order_item
                WHERE purchase_order_id=:purchase AND id IN (:items)
                ORDER BY product_variant_id,id
                """).param("purchase", orderId).param("items", itemIds)
                .query((r, index) -> new ReceiptTarget(r.getLong("id"), r.getLong("product_variant_id"))).list();
    }

    public boolean receiveItem(long itemId, int quantity) {
        return jdbc.sql("""
                UPDATE purchase_order_item SET received_quantity=received_quantity+:quantity
                WHERE id=:id AND ordered_quantity-received_quantity-cancelled_quantity>=:quantity
                """).param("id", itemId).param("quantity", quantity).update() == 1;
    }

    public boolean hasRemaining(long orderId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM purchase_order_item
                               WHERE purchase_order_id=:purchase AND ordered_quantity>received_quantity+cancelled_quantity)
                """).param("purchase", orderId).query(Boolean.class).single();
    }

    // 입고 누계와 입고 행은 유지하고 현재 미입고 수량만 취소한다.
    public int cancelRemaining(long id) {
        return jdbc.sql("""
                UPDATE purchase_order_item SET cancelled_quantity=ordered_quantity-received_quantity
                WHERE purchase_order_id=:purchase AND ordered_quantity>received_quantity+cancelled_quantity
                """).param("purchase", id).update();
    }

    public List<Draft> list(Long supplier, String status, Search page) {
        var filter = " WHERE 1=1" + (supplier == null ? "" : " AND supplier_id=:supplier")
                + (status == null ? "" : " AND status=:status");
        var query = jdbc.sql(PURCHASE + filter + " ORDER BY requested_at DESC,id DESC LIMIT :limit OFFSET :offset")
                .param("limit", page.size() + 1).param("offset", page.offset());
        if (supplier != null) {
            query.param("supplier", supplier);
        }
        if (status != null) {
            query.param("status", status);
        }
        return query.query(PurchaseRepository::draft).list();
    }

    public List<Draft> receivable(String code, Search page) {
        String filter = code == null ? "" : " AND order_number=:code";
        var query = jdbc.sql(PURCHASE + " WHERE status IN ('CONFIRMED','PARTIALLY_RECEIVED')" + filter
                        + " ORDER BY requested_at DESC,id DESC LIMIT :limit OFFSET :offset")
                .param("limit", page.size() + 1).param("offset", page.offset());
        if (code != null) {
            query.param("code", code);
        }
        return query.query(PurchaseRepository::draft).list();
    }

    public void addLine(long purchase, long variant, PurchaseCreate.Item item) {
        jdbc.sql("""
                INSERT INTO purchase_order_item (purchase_order_id,product_variant_id,ordered_quantity,unit_cost)
                VALUES (:purchase,:variant,:quantity,:cost)
                """).param("purchase", purchase).param("variant", variant).param("quantity", item.quantity())
                .param("cost", new BigDecimal(item.unitCost())).update();
    }

    public List<Line> items(List<Long> purchases) {
        if (purchases.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT i.id,i.purchase_order_id,v.sku_code,i.ordered_quantity,i.received_quantity,i.cancelled_quantity,
                       i.ordered_quantity-i.received_quantity-i.cancelled_quantity AS remaining_quantity,i.unit_cost
                FROM purchase_order_item i JOIN product_variant v ON v.id=i.product_variant_id
                WHERE i.purchase_order_id IN (:purchases) ORDER BY i.purchase_order_id,i.id
                """).param("purchases", purchases).query((row, index) -> new Line(row.getLong("purchase_order_id"),
                new Item(Long.toString(row.getLong("id")), row.getString("sku_code"), row.getInt("ordered_quantity"),
                        row.getInt("received_quantity"), row.getInt("cancelled_quantity"), row.getInt("remaining_quantity"),
                        row.getBigDecimal("unit_cost").toPlainString()))).list();
    }

    private static Draft draft(ResultSet row, int index) throws SQLException {
        return new Draft(row.getLong("id"), row.getString("order_number"), row.getLong("supplier_id"),
                row.getString("status"), row.getLong("requested_by_employee_id"),
                row.getObject("approved_by_employee_id", Long.class),
                row.getObject("requested_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), row.getString("request_hash"));
    }
}
