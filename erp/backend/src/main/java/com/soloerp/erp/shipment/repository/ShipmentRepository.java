package com.soloerp.erp.shipment.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.shipment.dto.Shipment;
import com.soloerp.erp.shipment.dto.Shipment.Item;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShipmentRepository {
    private static final String SHIPMENT = """
            SELECT o.id,o.shipment_code,r.reservation_code,r.external_transaction_id,l.code AS location_code,o.confirmed_at
            FROM outbound o
            JOIN inventory_reservation r ON r.id=o.reservation_id
            JOIN location l ON l.id=o.location_id
            """;

    private final JdbcClient jdbc;

    ShipmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Row(long id, String code, String reservationCode, String externalId, String locationCode, Instant confirmedAt) {
        public Shipment response(List<Item> items) {
            return new Shipment(code, reservationCode, externalId, locationCode, confirmedAt, items);
        }
    }

    public record Line(long shipmentId, Item item) {
    }

    public void insert(String code, long reservationId, long locationId, long employeeId, Instant confirmedAt) {
        jdbc.sql("""
                INSERT INTO outbound (shipment_code,reservation_id,location_id,status,confirmed_at,confirmed_by_employee_id)
                VALUES (:code,:reservation,:location,'CONFIRMED',:confirmed,:employee)
                """).param("code", code).param("reservation", reservationId).param("location", locationId)
                .param("confirmed", LocalDateTime.ofInstant(confirmedAt, ZoneOffset.UTC)).param("employee", employeeId).update();
    }

    // 예약 전량 출고에서 품목·수량은 잠긴 예약이 기록한 값을 그대로 사용한다.
    public void copyLines(long shipmentId, long reservationId) {
        jdbc.sql("""
                INSERT INTO outbound_item (outbound_id,reservation_item_id,quantity)
                SELECT :shipment,ri.id,ri.quantity FROM inventory_reservation_item ri WHERE ri.reservation_id=:reservation
                """).param("shipment", shipmentId).param("reservation", reservationId).update();
    }

    public Optional<Row> forReservation(long id) {
        return jdbc.sql(SHIPMENT + " WHERE o.reservation_id=:reservation")
                .param("reservation", id).query(ShipmentRepository::row).optional();
    }

    public Optional<Row> detail(long locationId, String code) {
        return jdbc.sql(SHIPMENT + " WHERE o.location_id=:location AND o.shipment_code=:code AND o.status='CONFIRMED'")
                .param("location", locationId).param("code", code).query(ShipmentRepository::row).optional();
    }

    public List<Row> list(long locationId, String reservationCode, Search page) {
        var filter = reservationCode == null ? "" : " AND r.reservation_code=:reservation";
        var query = jdbc.sql(SHIPMENT
                        + " WHERE o.location_id=:location AND o.shipment_code IS NOT NULL AND o.status='CONFIRMED'" + filter
                        + " ORDER BY o.confirmed_at DESC,o.id DESC LIMIT :limit OFFSET :offset")
                .param("location", locationId).param("limit", page.size() + 1).param("offset", page.offset());
        if (reservationCode != null) {
            query.param("reservation", reservationCode);
        }
        return query.query(ShipmentRepository::row).list();
    }

    public List<Line> lines(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT oi.outbound_id,v.sku_code,oi.quantity FROM outbound_item oi
                JOIN inventory_reservation_item ri ON ri.id=oi.reservation_item_id
                JOIN inventory i ON i.id=ri.inventory_id
                JOIN product_variant v ON v.id=i.product_variant_id
                WHERE oi.outbound_id IN (:ids) ORDER BY oi.outbound_id,v.id,i.location_id
                """).param("ids", ids).query((r, index) -> new Line(r.getLong("outbound_id"),
                new Item(r.getString("sku_code"), r.getInt("quantity")))).list();
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        var confirmed = row.getObject("confirmed_at", LocalDateTime.class);
        return new Row(row.getLong("id"), row.getString("shipment_code"), row.getString("reservation_code"),
                row.getString("external_transaction_id"), row.getString("location_code"),
                confirmed == null ? null : confirmed.toInstant(ZoneOffset.UTC));
    }
}
