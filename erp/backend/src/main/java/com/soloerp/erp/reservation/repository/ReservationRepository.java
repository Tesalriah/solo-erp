package com.soloerp.erp.reservation.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ReservationRepository {
    private static final String RESERVATION = """
            SELECT r.id, r.reservation_code, r.source_system, r.reservation_request_id, r.external_transaction_id,
                   r.request_hash, r.location_id,
                   (SELECT l.code FROM location l WHERE l.id=r.location_id) AS location_code,
                   r.status, r.created_at, r.expires_at
            FROM inventory_reservation r
            """;
    private final JdbcClient jdbc;

    ReservationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Location(long id, String type) {
    }

    public record Memo(String hash, String result) {
    }

    public record Row(long id, String code, String source, String requestId, String externalId, String hash,
                      long locationId, String locationCode, String status, Instant createdAt, Instant expiresAt) {
    }

    public record Candidate(long inventoryId, String skuCode) {
    }

    public record Line(long reservationId, long inventoryId, long variantId, String skuCode, int quantity) {
    }

    public Optional<Location> activeLocation(String code) {
        return jdbc.sql("SELECT id, type FROM location WHERE code=:code AND active=true")
                .param("code", code).query((r, n) -> new Location(r.getLong("id"), r.getString("type"))).optional();
    }

    // 동일 멱등 키는 DB 유일 키와 잠금으로 한 트랜잭션씩 처리한다.
    public Memo lockMemo(String source, String operation, String key, String hash) {
        jdbc.sql("""
                INSERT INTO idempotency_record (source_system, operation, idempotency_key, request_hash, status, created_at)
                VALUES (:source, :operation, :key, :hash, 'PROCESSING', UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE id=id
                """).param("source", source).param("operation", operation).param("key", key).param("hash", hash).update();
        return jdbc.sql("""
                SELECT request_hash, result_body FROM idempotency_record
                WHERE source_system=:source AND operation=:operation AND idempotency_key=:key FOR UPDATE
                """).param("source", source).param("operation", operation).param("key", key)
                .query((r, n) -> new Memo(r.getString("request_hash"), r.getString("result_body"))).single();
    }

    public void complete(String source, String operation, String key, int status, String result) {
        jdbc.sql("""
                UPDATE idempotency_record SET status='COMPLETED', result_code=:status,
                    result_body=:result, completed_at=UTC_TIMESTAMP(6)
                WHERE source_system=:source AND operation=:operation AND idempotency_key=:key
                """).param("status", status).param("result", result).param("source", source)
                .param("operation", operation).param("key", key).update();
    }

    public void purgeMemos() {
        jdbc.sql("""
                DELETE FROM idempotency_record WHERE operation IN ('RESERVATION_CREATE','RESERVATION_RELEASE','SALE_CONFIRM','SHIPMENT_CONFIRM')
                AND completed_at < UTC_TIMESTAMP(6) - INTERVAL 7 DAY ORDER BY completed_at LIMIT 300
                """).update();
    }

    public void tryAdd(String code, String source, String requestId, String externalId, String hash, long locationId,
                       Instant createdAt, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO inventory_reservation
                    (reservation_code, source_system, reservation_request_id, external_transaction_id, request_hash,
                     location_id, status, created_at, expires_at)
                VALUES (:code, :source, :requestId, :externalId, :hash, :locationId, 'ACTIVE', :createdAt, :expiresAt)
                ON DUPLICATE KEY UPDATE id=id
                """).param("code", code).param("source", source).param("requestId", requestId).param("externalId", externalId)
                .param("hash", hash).param("locationId", locationId).param("createdAt", utc(createdAt))
                .param("expiresAt", expiresAt == null ? null : utc(expiresAt)).update();
    }

    public Optional<Row> byRequest(String source, String requestId) {
        return jdbc.sql(RESERVATION + " WHERE r.source_system=:source AND r.reservation_request_id=:requestId")
                .param("source", source).param("requestId", requestId).query(ReservationRepository::row).optional();
    }

    public Optional<Row> lockActive(String source, String externalId) {
        return jdbc.sql(RESERVATION + " WHERE r.source_system=:source AND r.active_external_transaction_id=:externalId FOR UPDATE")
                .param("source", source).param("externalId", externalId).query(ReservationRepository::row).optional();
    }

    public Optional<Row> byCode(String source, String code, boolean lock) {
        return jdbc.sql(RESERVATION + " WHERE r.source_system=:source AND r.reservation_code=:code"
                        + (lock ? " FOR UPDATE" : ""))
                .param("source", source).param("code", code).query(ReservationRepository::row).optional();
    }

    public List<Row> list(String source, List<String> locations, String externalId, String requestId, Search page) {
        String sql = RESERVATION + """
                WHERE r.source_system=:source AND r.external_transaction_id=:externalId
                AND r.location_id IN (SELECT id FROM location WHERE code IN (:locations))
                """;
        if (requestId != null) {
            sql += " AND r.reservation_request_id=:requestId";
        }
        var query = jdbc.sql(sql + " ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .param("source", source).param("externalId", externalId).param("locations", locations)
                .param("limit", page.size() + 1).param("offset", page.offset());
        if (requestId != null) {
            query.param("requestId", requestId);
        }
        return query.query(ReservationRepository::row).list();
    }

    // 직원 조회는 소속 장소 ID를 항상 SQL에 포함한다.
    public Optional<Row> staffDetail(long locationId, String code) {
        return jdbc.sql(RESERVATION + " WHERE r.location_id=:locationId AND r.reservation_code=:code")
                .param("locationId", locationId).param("code", code).query(ReservationRepository::row).optional();
    }

    public List<Row> staffList(long locationId, String status, String externalId, Search page) {
        var sql = RESERVATION + " WHERE r.location_id=:locationId"
                + (status == null ? "" : " AND r.status=:status")
                + (externalId == null ? "" : " AND r.external_transaction_id=:externalId");
        var query = jdbc.sql(sql + " ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .param("locationId", locationId).param("limit", page.size() + 1).param("offset", page.offset());
        if (status != null) {
            query.param("status", status);
        }
        if (externalId != null) {
            query.param("externalId", externalId);
        }
        return query.query(ReservationRepository::row).list();
    }

    public List<Candidate> candidates(long locationId, List<String> codes) {
        return jdbc.sql("""
                SELECT i.id, v.sku_code FROM inventory i
                JOIN product_variant v ON v.id=i.product_variant_id
                WHERE i.location_id=:locationId AND v.sku_code IN (:codes)
                ORDER BY v.id, i.location_id
                """).param("locationId", locationId).param("codes", codes)
                .query((r, n) -> new Candidate(r.getLong("id"), r.getString("sku_code"))).list();
    }

    // 고정 순서로 호출하며 수량·활성·보류 조건을 확인하는 같은 SQL에서 예약 수량을 바꾼다.
    public boolean allocate(long inventoryId, int quantity) {
        return jdbc.sql("""
                UPDATE inventory i JOIN product_variant v ON v.id=i.product_variant_id
                JOIN product p ON p.id=v.product_id
                SET i.reserved_quantity=i.reserved_quantity + :quantity
                WHERE i.id=:id AND i.on_hand_quantity - i.reserved_quantity >= :quantity
                      AND NOT i.reservation_on_hold AND v.active=true AND p.active=true
                """).param("id", inventoryId).param("quantity", quantity).update() == 1;
    }

    public String allocationFailure(long inventoryId) {
        return jdbc.sql("""
                SELECT CASE WHEN i.reservation_on_hold THEN 'RESERVATION_ON_HOLD'
                            WHEN NOT v.active OR NOT p.active THEN 'STATE_CONFLICT'
                            ELSE 'INSUFFICIENT_STOCK' END
                FROM inventory i JOIN product_variant v ON v.id=i.product_variant_id
                JOIN product p ON p.id=v.product_id WHERE i.id=:id
                """).param("id", inventoryId).query(String.class).single();
    }

    public void addLine(long reservationId, long inventoryId, int quantity) {
        jdbc.sql("""
                INSERT INTO inventory_reservation_item (reservation_id, inventory_id, quantity)
                VALUES (:reservation, :inventory, :quantity)
                """).param("reservation", reservationId).param("inventory", inventoryId).param("quantity", quantity).update();
    }

    public List<Line> lines(List<Long> reservations) {
        if (reservations.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT ri.reservation_id, i.id AS inventory_id, v.id AS variant_id, v.sku_code, ri.quantity
                FROM inventory_reservation_item ri JOIN inventory i ON i.id=ri.inventory_id
                JOIN product_variant v ON v.id=i.product_variant_id
                WHERE ri.reservation_id IN (:ids) ORDER BY ri.reservation_id, v.id, i.location_id
                """).param("ids", reservations).query((r, n) ->
                new Line(r.getLong("reservation_id"), r.getLong("inventory_id"), r.getLong("variant_id"),
                        r.getString("sku_code"), r.getInt("quantity"))).list();
    }

    public boolean release(long inventoryId, int quantity) {
        return jdbc.sql("""
                UPDATE inventory SET reserved_quantity=reserved_quantity - :quantity
                WHERE id=:id AND reserved_quantity >= :quantity
                """).param("id", inventoryId).param("quantity", quantity).update() == 1;
    }

    // 판매 확정과 출고에서 보유·예약 수량을 같은 행 갱신으로 차감한다.
    public boolean consume(long inventoryId, int quantity) {
        return jdbc.sql("""
                UPDATE inventory SET on_hand_quantity=on_hand_quantity - :quantity,
                                     reserved_quantity=reserved_quantity - :quantity
                WHERE id=:id AND on_hand_quantity >= :quantity AND reserved_quantity >= :quantity
                """).param("id", inventoryId).param("quantity", quantity).update() == 1;
    }

    public void settle(long reservationId, String status, Instant confirmedAt) {
        jdbc.sql("UPDATE inventory_reservation SET status=:status, confirmed_at=:confirmed WHERE id=:id")
                .param("id", reservationId).param("status", status).param("confirmed", utc(confirmedAt)).update();
    }

    public void changeStatus(long reservationId, String status) {
        jdbc.sql("UPDATE inventory_reservation SET status=:status WHERE id=:id")
                .param("id", reservationId).param("status", status).update();
    }

    public void history(long inventoryId, String event, String reservationId, int reservedDelta) {
        history(inventoryId, event, reservationId, 0, reservedDelta);
    }

    public void history(long inventoryId, String event, String referenceId, int onHandDelta, int reservedDelta) {
        history(inventoryId, event, referenceId, onHandDelta, reservedDelta, null);
    }

    public void history(long inventoryId, String event, String referenceId, int onHandDelta, int reservedDelta, Long employeeId) {
        jdbc.sql("""
                INSERT INTO inventory_history (inventory_id,event_type,reference_id,actor_employee_id,occurred_at,
                    on_hand_before,on_hand_after,reserved_before,reserved_after,defective_before,defective_after)
                SELECT i.id,:event,:reference,:employee,UTC_TIMESTAMP(6),
                    CAST(i.on_hand_quantity AS SIGNED) - :onHandDelta,i.on_hand_quantity,
                    CAST(i.reserved_quantity AS SIGNED) - :delta,i.reserved_quantity,i.defective_quantity,i.defective_quantity
                FROM inventory i WHERE i.id=:id
                """).param("id", inventoryId).param("event", event).param("reference", referenceId)
                .param("onHandDelta", onHandDelta).param("delta", reservedDelta).param("employee", employeeId).update();
    }

    public List<String> expiredShopCodes() {
        return jdbc.sql("""
                SELECT reservation_code FROM inventory_reservation
                WHERE status='ACTIVE' AND source_system='SHOP' AND expires_at <= UTC_TIMESTAMP(6)
                ORDER BY expires_at,id LIMIT 100
                """).query(String.class).list();
    }

    private static Row row(ResultSet r, int index) throws SQLException {
        var expiry = r.getObject("expires_at", LocalDateTime.class);
        return new Row(r.getLong("id"), r.getString("reservation_code"), r.getString("source_system"),
                r.getString("reservation_request_id"), r.getString("external_transaction_id"), r.getString("request_hash"),
                r.getLong("location_id"), r.getString("location_code"), r.getString("status"),
                r.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                expiry == null ? null : expiry.toInstant(ZoneOffset.UTC));
    }

    private static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }
}
