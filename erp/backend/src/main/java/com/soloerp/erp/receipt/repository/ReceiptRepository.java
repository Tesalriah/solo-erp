package com.soloerp.erp.receipt.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.receipt.dto.Receipt;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ReceiptRepository {
    private static final String RECEIPT = """
            SELECT b.id,b.receipt_number,b.location_id,l.code AS location_code,b.confirmed_at,b.request_hash,o.order_number
            FROM inbound b JOIN purchase_order o ON o.id=b.purchase_order_id JOIN location l ON l.id=b.location_id
            """;
    private final JdbcClient jdbc;

    ReceiptRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Row(long id, String code, String orderCode, long locationId, String locationCode, Instant confirmedAt, String hash) {
        public Receipt response(List<Receipt.Line> items) {
            return new Receipt(code, orderCode, locationCode, confirmedAt, items);
        }
    }

    public record Line(long receiptId, Receipt.Line item) {
    }

    public boolean activeLocation(long id) {
        return jdbc.sql("SELECT id FROM location WHERE id=:id AND active=true FOR SHARE")
                .param("id", id).query(Long.class).optional().isPresent();
    }

    public void tryCreate(String code, long order, long location, long employee, String request, String hash) {
        jdbc.sql("""
                INSERT INTO inbound (receipt_number,purchase_order_id,location_id,status,confirmed_at,
                                     confirmed_by_employee_id,receipt_request_id,request_hash)
                VALUES (:code,:order,:location,'CONFIRMED',UTC_TIMESTAMP(6),:employee,:request,:hash)
                ON DUPLICATE KEY UPDATE id=id
                """).param("code", code).param("order", order).param("location", location).param("employee", employee)
                .param("request", request).param("hash", hash).update();
    }

    public Optional<Row> byRequest(long employee, String request) {
        return jdbc.sql(RECEIPT + " WHERE b.confirmed_by_employee_id=:employee AND b.receipt_request_id=:request")
                .param("employee", employee).param("request", request).query(ReceiptRepository::row).optional();
    }

    public Optional<Row> detail(long location, String code) {
        return jdbc.sql(RECEIPT + " WHERE b.location_id=:location AND b.receipt_number=:code AND b.status='CONFIRMED' AND b.confirmed_at IS NOT NULL")
                .param("location", location).param("code", code).query(ReceiptRepository::row).optional();
    }

    public List<Row> list(long location, String orderCode, Search page) {
        var filter = orderCode == null ? "" : " AND o.order_number=:order";
        var query = jdbc.sql(RECEIPT + " WHERE b.location_id=:location AND b.status='CONFIRMED' AND b.confirmed_at IS NOT NULL" + filter
                        + " ORDER BY b.confirmed_at DESC,b.id DESC LIMIT :limit OFFSET :offset")
                .param("location", location).param("limit", page.size() + 1).param("offset", page.offset());
        if (orderCode != null) {
            query.param("order", orderCode);
        }
        return query.query(ReceiptRepository::row).list();
    }

    public void addLine(long receiptId, long purchaseItemId, int quantity) {
        jdbc.sql("""
                INSERT INTO inbound_item (inbound_id,purchase_order_item_id,quantity)
                VALUES (:receipt,:item,:quantity)
                """).param("receipt", receiptId).param("item", purchaseItemId).param("quantity", quantity).update();
    }

    public List<Line> lines(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT inbound_id,purchase_order_item_id,quantity
                FROM inbound_item WHERE inbound_id IN (:ids) ORDER BY inbound_id,purchase_order_item_id
                """).param("ids", ids).query((r, index) -> new Line(r.getLong("inbound_id"),
                new Receipt.Line(Long.toString(r.getLong("purchase_order_item_id")), r.getInt("quantity")))).list();
    }

    // 최초 입고는 SKU·장소의 유일 키로 재고 행을 만들고 기존 행은 그대로 잠근다.
    public long ensureStock(long variant, long location) {
        jdbc.sql("""
                INSERT INTO inventory (product_variant_id,location_id) VALUES (:variant,:location)
                ON DUPLICATE KEY UPDATE id=id
                """).param("variant", variant).param("location", location).update();
        return jdbc.sql("SELECT id FROM inventory WHERE product_variant_id=:variant AND location_id=:location")
                .param("variant", variant).param("location", location).query(Long.class).single();
    }

    public boolean addOnHand(long inventory, int quantity) {
        return jdbc.sql("""
                UPDATE inventory SET on_hand_quantity=on_hand_quantity+:quantity
                WHERE id=:inventory AND on_hand_quantity<=2147483647-:quantity
                """).param("inventory", inventory).param("quantity", quantity).update() == 1;
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        return new Row(row.getLong("id"), row.getString("receipt_number"), row.getString("order_number"),
                row.getLong("location_id"), row.getString("location_code"),
                row.getObject("confirmed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), row.getString("request_hash"));
    }
}
