package com.soloerp.erp.transfer.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.transfer.dto.StockTransfer;
import com.soloerp.erp.transfer.dto.StockTransfer.Line;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TransferRepository {
    private static final String TRANSFER = """
            SELECT t.id,t.transfer_number,t.source_location_id,t.destination_location_id,
                   s.code AS source_code,d.code AS destination_code,t.status,t.request_hash,t.dispatch_hash,
                   t.requested_by_employee_id,t.approved_by_employee_id
            FROM stock_transfer t
            JOIN location s ON s.id=t.source_location_id
            JOIN location d ON d.id=t.destination_location_id
            """;
    private static final String ASSIGNED = " (t.source_location_id=:location OR t.destination_location_id=:location)";
    private final JdbcClient jdbc;

    TransferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Location(long id, String type) {
    }

    public record Variant(long id, String sku) {
    }

    public record TransferLine(long transferId, Line item) {
    }

    public record Row(long id, String code, long sourceId, String sourceCode, String destinationCode,
                      String status, String hash, String dispatchHash, long requestedBy, Long approvedBy) {
        public StockTransfer response(List<Line> items) {
            return new StockTransfer(code, sourceCode, destinationCode, status, Long.toString(requestedBy),
                    approvedBy == null ? null : approvedBy.toString(), items);
        }
    }

    public Optional<Location> activeLocation(String code) {
        return jdbc.sql("SELECT id,type FROM location WHERE code=:code AND active=true FOR SHARE")
                .param("code", code).query((r, n) -> new Location(r.getLong("id"), r.getString("type"))).optional();
    }

    public List<Variant> activeVariants(List<String> skus) {
        return jdbc.sql("""
                SELECT v.id,v.sku_code FROM product_variant v JOIN product p ON p.id=v.product_id
                WHERE v.sku_code IN (:skus) AND v.active=true AND p.active=true ORDER BY v.id FOR SHARE
                """).param("skus", skus).query((r, n) -> new Variant(r.getLong("id"), r.getString("sku_code"))).list();
    }

    public void tryAdd(String code, long source, long destination, long employee, String request, String hash) {
        jdbc.sql("""
                INSERT INTO stock_transfer (transfer_number,source_location_id,destination_location_id,status,
                                            requested_at,requested_by_employee_id,transfer_request_id,request_hash)
                VALUES (:code,:source,:destination,'REQUESTED',UTC_TIMESTAMP(6),:employee,:request,:hash)
                ON DUPLICATE KEY UPDATE id=id
                """).param("code", code).param("source", source).param("destination", destination)
                .param("employee", employee).param("request", request).param("hash", hash).update();
    }

    public void addLine(long transfer, long variant, int quantity) {
        jdbc.sql("""
                INSERT INTO stock_transfer_item (stock_transfer_id,product_variant_id,requested_quantity)
                VALUES (:transfer,:variant,:quantity)
                """).param("transfer", transfer).param("variant", variant).param("quantity", quantity).update();
    }

    public Optional<Row> byRequest(long employee, String request) {
        return jdbc.sql(TRANSFER + " WHERE t.requested_by_employee_id=:employee AND t.transfer_request_id=:request")
                .param("employee", employee).param("request", request).query(TransferRepository::row).optional();
    }

    public Optional<Row> detail(long location, String code) {
        return jdbc.sql(TRANSFER + " WHERE" + ASSIGNED + " AND t.transfer_number=:code")
                .param("location", location).param("code", code).query(TransferRepository::row).optional();
    }

    // 결정과 후속 출고가 같은 이동 헤더를 잠그도록 한다.
    public Optional<Row> lockSource(long source, String code) {
        return jdbc.sql(TRANSFER + " WHERE t.source_location_id=:source AND t.transfer_number=:code FOR UPDATE")
                .param("source", source).param("code", code).query(TransferRepository::row).optional();
    }

    public List<Row> list(long location, String status, Search page) {
        String filter = status == null ? "" : " AND t.status=:status";
        var query = jdbc.sql(TRANSFER + " WHERE" + ASSIGNED + filter
                        + " ORDER BY t.requested_at DESC,t.id DESC LIMIT :limit OFFSET :offset")
                .param("location", location).param("limit", page.size() + 1).param("offset", page.offset());
        if (status != null) {
            query.param("status", status);
        }
        return query.query(TransferRepository::row).list();
    }

    public void decide(long id, boolean approved, long employee, String reason) {
        jdbc.sql("""
                UPDATE stock_transfer
                SET status=:status,approved_by_employee_id=:employee,
                    approved_at=CASE WHEN :approved THEN UTC_TIMESTAMP(6) ELSE NULL END,decision_reason=:reason
                WHERE id=:id
                """).param("status", approved ? "APPROVED" : "REJECTED").param("employee", approved ? employee : null)
                .param("approved", approved).param("reason", reason).param("id", id).update();
    }

    public record DispatchLine(long lineId, String sku, int requested, Long inventoryId) {
    }

    // 품목을 SKU 내부 ID 순서로 갱신해 여러 출고가 겹칠 때 잠금 역순을 줄인다.
    public List<DispatchLine> dispatchLines(long transfer, long source, List<String> skus) {
        return jdbc.sql("""
                SELECT ti.id,v.sku_code,ti.requested_quantity,i.id AS inventory_id
                FROM stock_transfer_item ti JOIN product_variant v ON v.id=ti.product_variant_id
                LEFT JOIN inventory i ON i.product_variant_id=v.id AND i.location_id=:source
                WHERE ti.stock_transfer_id=:transfer AND v.sku_code IN (:skus)
                ORDER BY v.id
                """).param("transfer", transfer).param("source", source).param("skus", skus)
                .query((r, n) -> new DispatchLine(r.getLong("id"), r.getString("sku_code"),
                        r.getInt("requested_quantity"), r.getObject("inventory_id", Long.class))).list();
    }

    // 예약 수량은 유지하고 같은 SQL에서 가용수량을 확인하여 출발지 정상재고만 차감한다.
    public boolean removeAvailable(long inventoryId, int quantity) {
        return jdbc.sql("""
                UPDATE inventory SET on_hand_quantity=on_hand_quantity-:quantity
                WHERE id=:id AND on_hand_quantity-reserved_quantity>=:quantity
                """).param("id", inventoryId).param("quantity", quantity).update() == 1;
    }

    public void recordDispatch(long itemId, int quantity, long employee) {
        jdbc.sql("UPDATE stock_transfer_item SET shipped_quantity=:quantity WHERE id=:id")
                .param("quantity", quantity).param("id", itemId).update();
        jdbc.sql("""
                INSERT INTO stock_transfer_event (transfer_item_id,event_type,observed_quantity,confirmed_quantity,
                                                  actor_employee_id,occurred_at)
                VALUES (:item,'DISPATCH',:quantity,:quantity,:employee,UTC_TIMESTAMP(6))
                """).param("item", itemId).param("quantity", quantity).param("employee", employee).update();
    }

    public void markDispatched(long transfer, String hash) {
        jdbc.sql("UPDATE stock_transfer SET status='IN_TRANSIT',dispatch_hash=:hash WHERE id=:id")
                .param("id", transfer).param("hash", hash).update();
    }

    public record Arrival(long id, String hash) {
    }

    public record ArrivalLine(long id, long variantId, String sku, int remaining) {
    }

    // 출고가 사용하는 이동 헤더를 도착지 권한 범위로 잠근다.
    public Optional<Row> lockDestination(long destination, String code) {
        return jdbc.sql(TRANSFER + " WHERE t.destination_location_id=:destination AND t.transfer_number=:code FOR UPDATE")
                .param("destination", destination).param("code", code).query(TransferRepository::row).optional();
    }

    public Optional<Arrival> arrival(long transfer, String request) {
        return jdbc.sql("SELECT id,request_hash FROM stock_transfer_arrival WHERE transfer_id=:id AND request_id=:request")
                .param("id", transfer).param("request", request)
                .query((r, n) -> new Arrival(r.getLong("id"), r.getString("request_hash"))).optional();
    }

    public void addArrival(long transfer, String request, String hash) {
        jdbc.sql("INSERT INTO stock_transfer_arrival (transfer_id,request_id,request_hash) VALUES (:id,:request,:hash)")
                .param("id", transfer).param("request", request).param("hash", hash).update();
    }

    // SKU 내부 ID 순서로 입고하여 서로 다른 이동 건이 같은 재고를 갱신할 때 순서를 맞춘다.
    public List<ArrivalLine> arrivalLines(long transfer, List<String> skus) {
        return jdbc.sql("""
                SELECT ti.id,v.id AS variant_id,v.sku_code,
                       ti.shipped_quantity-ti.received_quantity-ti.approved_loss_quantity AS remaining
                FROM stock_transfer_item ti JOIN product_variant v ON v.id=ti.product_variant_id
                WHERE ti.stock_transfer_id=:transfer AND ti.shipped_quantity>0 AND v.sku_code IN (:skus)
                ORDER BY v.id
                """).param("transfer", transfer).param("skus", skus)
                .query((r, n) -> new ArrivalLine(r.getLong("id"), r.getLong("variant_id"),
                        r.getString("sku_code"), r.getInt("remaining"))).list();
    }

    public void recordArrival(long arrival, long line, int observed, int confirmed, long employee) {
        jdbc.sql("""
                INSERT INTO stock_transfer_event (arrival_id,transfer_item_id,event_type,observed_quantity,
                                                  confirmed_quantity,actor_employee_id,occurred_at)
                VALUES (:arrival,:item,'ARRIVAL',:observed,:confirmed,:employee,UTC_TIMESTAMP(6))
                """).param("arrival", arrival).param("item", line).param("observed", observed)
                .param("confirmed", confirmed).param("employee", employee).update();
        if (confirmed > 0) {
            jdbc.sql("UPDATE stock_transfer_item SET received_quantity=received_quantity+:quantity WHERE id=:id")
                    .param("id", line).param("quantity", confirmed).update();
        }
    }

    public void refreshArrivalStatus(long transfer) {
        jdbc.sql("""
                UPDATE stock_transfer t SET t.status=CASE
                    WHEN EXISTS (
                        SELECT 1 FROM stock_transfer_item i WHERE i.stock_transfer_id=t.id
                        AND COALESCE((SELECT SUM(e.observed_quantity-e.confirmed_quantity) FROM stock_transfer_event e
                                      WHERE e.transfer_item_id=i.id AND e.event_type='ARRIVAL'),0)
                          > COALESCE((SELECT SUM(x.quantity) FROM stock_transfer_exception x WHERE x.transfer_item_id=i.id
                                        AND x.exception_type='EXCESS_ADJUSTMENT' AND x.status='APPROVED'),0)
                    ) THEN 'EXCEPTION'
                    WHEN EXISTS (SELECT 1 FROM stock_transfer_item i WHERE i.stock_transfer_id=t.id
                                   AND i.shipped_quantity>i.received_quantity+i.approved_loss_quantity) THEN 'IN_TRANSIT'
                    ELSE 'COMPLETED' END
                WHERE t.id=:id
                """).param("id", transfer).update();
    }

    public List<TransferLine> lines(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT i.stock_transfer_id,v.sku_code,i.requested_quantity,i.shipped_quantity,i.received_quantity,
                       i.approved_loss_quantity,i.shipped_quantity-i.received_quantity-i.approved_loss_quantity AS in_transit
                FROM stock_transfer_item i JOIN product_variant v ON v.id=i.product_variant_id
                WHERE i.stock_transfer_id IN (:ids) ORDER BY i.stock_transfer_id,v.sku_code
                """).param("ids", ids).query((r, n) -> new TransferLine(r.getLong("stock_transfer_id"),
                new Line(r.getString("sku_code"), r.getInt("requested_quantity"), r.getInt("shipped_quantity"),
                        r.getInt("received_quantity"), r.getInt("approved_loss_quantity"), r.getInt("in_transit")))).list();
    }

    private static Row row(ResultSet r, int n) throws SQLException {
        return new Row(r.getLong("id"), r.getString("transfer_number"), r.getLong("source_location_id"),
                r.getString("source_code"), r.getString("destination_code"), r.getString("status"),
                r.getString("request_hash"), r.getString("dispatch_hash"), r.getLong("requested_by_employee_id"),
                r.getObject("approved_by_employee_id", Long.class));
    }
}
