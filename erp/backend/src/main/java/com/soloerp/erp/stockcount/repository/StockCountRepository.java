package com.soloerp.erp.stockcount.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.stockcount.dto.StockCount;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class StockCountRepository {
    private static final String CODE = "COALESCE(c.count_code,CONCAT('CNT-',c.id))";
    private static final String COUNT = """
            SELECT c.id,%s AS count_code,c.request_hash,c.decision_hash,l.code AS location_code,c.status,c.recorded_at,
                   c.requested_by_employee_id,c.approved_by_employee_id
            FROM stock_count c JOIN location l ON l.id=c.location_id
            """.formatted(CODE);
    private final JdbcClient jdbc;

    StockCountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Row(long id, String code, String hash, String decisionHash, String location, String status,
                      Instant at, long requester, Long approver) {
        public StockCount response(List<StockCount.Line> items) {
            return new StockCount(code, location, status, Long.toString(requester),
                    approver == null ? null : approver.toString(), at, items);
        }
    }

    public record Variant(long id, String sku) {
    }

    public record Snapshot(int onHand, int reserved, boolean hold) {
    }

    public record Line(long countId, StockCount.Line item) {
    }

    public boolean activeLocation(long id) {
        return jdbc.sql("SELECT id FROM location WHERE id=:id AND active=true FOR SHARE")
                .param("id", id).query(Long.class).optional().isPresent();
    }

    // 재고 행을 SKU 내부 ID 순서로 갱신하여 동시 예약과 잠금 순서를 맞춘다.
    public List<Variant> variants(List<String> skus) {
        return jdbc.sql("""
                SELECT v.id,v.sku_code FROM product_variant v JOIN product p ON p.id=v.product_id
                WHERE v.sku_code IN (:codes) AND v.active=true AND p.active=true ORDER BY v.id FOR SHARE
                """).param("codes", skus).query((r, n) -> new Variant(r.getLong("id"), r.getString("sku_code"))).list();
    }

    public void tryAdd(String code, long location, long employee, String key, String hash, String reason) {
        jdbc.sql("""
                INSERT INTO stock_count (count_code,location_id,status,recorded_at,requested_by_employee_id,
                                         count_request_id,request_hash,reason)
                VALUES (:code,:location,'PENDING_APPROVAL',UTC_TIMESTAMP(6),:employee,:key,:hash,:reason)
                ON DUPLICATE KEY UPDATE id=id
                """).param("code", code).param("location", location).param("employee", employee)
                .param("key", key).param("hash", hash).param("reason", reason).update();
    }

    public Optional<Row> byRequest(long employee, String request) {
        return jdbc.sql(COUNT + " WHERE c.requested_by_employee_id=:employee AND c.count_request_id=:request")
                .param("employee", employee).param("request", request).query(StockCountRepository::row).optional();
    }

    public Optional<Row> detail(long location, String code) {
        return jdbc.sql(COUNT + " WHERE c.location_id=:location AND " + CODE + "=:code")
                .param("location", location).param("code", code).query(StockCountRepository::row).optional();
    }

    public List<Row> list(long location, String status, Search page) {
        String filter = status == null ? "" : " AND c.status=:status";
        var query = jdbc.sql(COUNT + " WHERE c.location_id=:location" + filter
                        + " ORDER BY c.recorded_at DESC,c.id DESC LIMIT :limit OFFSET :offset")
                .param("location", location).param("limit", page.size() + 1).param("offset", page.offset());
        if (status != null) {
            query.param("status", status);
        }
        return query.query(StockCountRepository::row).list();
    }

    public Snapshot snapshot(long inventoryId) {
        return jdbc.sql("""
                SELECT on_hand_quantity,reserved_quantity,reservation_on_hold
                FROM inventory WHERE id=:id FOR UPDATE
                """).param("id", inventoryId).query((r, n) -> new Snapshot(r.getInt("on_hand_quantity"),
                r.getInt("reserved_quantity"), r.getBoolean("reservation_on_hold"))).single();
    }

    public void addLine(long countId, long inventoryId, int counted, Snapshot before, String why) {
        jdbc.sql("""
                INSERT INTO stock_count_item (stock_count_id,inventory_id,counted_quantity,book_quantity,reserved_at_count,hold_reason)
                VALUES (:count,:inventory,:counted,:book,:reserved,:reason)
                """).param("count", countId).param("inventory", inventoryId).param("counted", counted)
                .param("book", before.onHand()).param("reserved", before.reserved()).param("reason", why).update();
    }

    public void hold(long inventory) {
        jdbc.sql("UPDATE inventory SET reservation_on_hold=true WHERE id=:id").param("id", inventory).update();
    }

    public void setOnHold(long count) {
        jdbc.sql("UPDATE stock_count SET status='ON_HOLD' WHERE id=:id").param("id", count).update();
    }

    public record AdjustmentLine(long id, long inventoryId, int counted, int book) {
    }

    // 실사 상태를 잠그되 같은 장소의 다른 실사까지 잠그지 않는다.
    public Optional<Row> lock(long location, String code) {
        return jdbc.sql(COUNT + " WHERE c.location_id=:location AND " + CODE + "=:code FOR UPDATE OF c")
                .param("location", location).param("code", code).query(StockCountRepository::row).optional();
    }

    public List<AdjustmentLine> adjustmentLines(long count) {
        return jdbc.sql("""
                SELECT ci.id,ci.inventory_id,ci.counted_quantity,ci.book_quantity FROM stock_count_item ci
                JOIN inventory i ON i.id=ci.inventory_id WHERE ci.stock_count_id=:count
                ORDER BY i.product_variant_id,i.location_id
                """).param("count", count).query((r, n) -> new AdjustmentLine(r.getLong("id"), r.getLong("inventory_id"),
                r.getInt("counted_quantity"), r.getInt("book_quantity"))).list();
    }

    public boolean latest(AdjustmentLine line) {
        return jdbc.sql("SELECT MAX(id) FROM stock_count_item WHERE inventory_id=:inventory")
                .param("inventory", line.inventoryId()).query(Long.class).single() == line.id();
    }

    public void recordConflict(AdjustmentLine line) {
        jdbc.sql("""
                UPDATE stock_count_item SET hold_reason='조정 후 정상 수량이 현재 예약 수량보다 적습니다.' WHERE id=:line
                """).param("line", line.id()).update();
    }

    // 현재 장부에 실사 차이를 반영하고 같은 재고 행의 신규 예약 보류를 해제한다.
    public void adjust(AdjustmentLine line, int quantity, int delta) {
        jdbc.sql("UPDATE inventory SET on_hand_quantity=:quantity,reservation_on_hold=false WHERE id=:id")
                .param("quantity", quantity).param("id", line.inventoryId()).update();
        jdbc.sql("UPDATE stock_count_item SET adjustment_quantity=:delta WHERE id=:id")
                .param("delta", delta).param("id", line.id()).update();
    }

    public void finish(long count, boolean approved, long employee, String hash, String reason) {
        jdbc.sql("""
                UPDATE stock_count SET status=:status,approved_by_employee_id=:employee,
                       approved_at=CASE WHEN :approved THEN UTC_TIMESTAMP(6) ELSE NULL END,
                       decision_reason=:reason,decision_hash=:hash WHERE id=:id
                """).param("status", approved ? "APPROVED" : "REJECTED").param("employee", approved ? employee : null)
                .param("approved", approved).param("reason", reason).param("hash", hash).param("id", count).update();
    }

    public List<Line> lines(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT ci.stock_count_id,v.sku_code,ci.counted_quantity,ci.book_quantity,ci.reserved_at_count,
                       (ci.hold_reason IS NOT NULL AND c.status<>'APPROVED' AND i.reservation_on_hold) AS on_hold
                FROM stock_count_item ci JOIN stock_count c ON c.id=ci.stock_count_id JOIN inventory i ON i.id=ci.inventory_id
                JOIN product_variant v ON v.id=i.product_variant_id
                WHERE ci.stock_count_id IN (:counts) ORDER BY ci.stock_count_id,v.sku_code
                """).param("counts", ids).query((r, n) -> new Line(r.getLong("stock_count_id"),
                new StockCount.Line(r.getString("sku_code"), r.getInt("counted_quantity"), r.getInt("book_quantity"),
                        r.getInt("reserved_at_count"), r.getBoolean("on_hold")))).list();
    }

    private static Row row(ResultSet r, int n) throws SQLException {
        return new Row(r.getLong("id"), r.getString("count_code"), r.getString("request_hash"), r.getString("decision_hash"),
                r.getString("location_code"), r.getString("status"),
                r.getObject("recorded_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                r.getLong("requested_by_employee_id"), r.getObject("approved_by_employee_id", Long.class));
    }
}
