package com.soloerp.erp.sales.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.sales.dto.IntegratedSale;
import com.soloerp.erp.sales.dto.SaleConfirm;
import com.soloerp.erp.sales.dto.SaleLine;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SaleRepository {
    private static final String SALE = """
            SELECT s.id,s.sale_code,s.source_system,s.external_transaction_id,r.reservation_code,
                   l.code AS location_code,s.request_hash,s.confirmed_at,s.recognized_at,s.shipped_at,
                   CASE WHEN s.source_system='POS' THEN 'COMPLETED'
                        WHEN s.shipped_at IS NOT NULL THEN 'SHIPPED'
                        WHEN r.status='RELEASED' THEN 'CANCELLED' ELSE 'CONFIRMED' END AS status
            FROM sales s JOIN inventory_reservation r ON r.id=s.reservation_id
            JOIN location l ON l.id=s.location_id
            """;
    private final JdbcClient jdbc;

    SaleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Row(long id, String code, String source, String externalId, String reservationCode,
                      String locationCode, String hash, String status, Instant confirmedAt,
                      Instant recognizedAt, Instant shippedAt) {
    }

    public void add(String code, String source, String hash, long reservationId, long locationId,
                    SaleConfirm input, Instant now) {
        jdbc.sql("""
                INSERT INTO sales (sale_code,source_system,external_transaction_id,location_id,reservation_id,
                                   payment_id,paid_at,confirmed_at,recognized_at,request_hash)
                VALUES (:code,:source,:external,:location,:reservation,:payment,:paid,:confirmed,:recognized,:hash)
                """).param("code", code).param("source", source).param("external", input.externalTransactionId())
                .param("location", locationId).param("reservation", reservationId).param("payment", input.paymentId())
                .param("paid", utc(input.paidAt())).param("confirmed", utc(now))
                .param("recognized", source.equals("POS") ? utc(now) : null).param("hash", hash).update();
    }

    // 주문 출고 시점에만 Shop 판매의 매출 인식과 출고 시각을 함께 확정한다.
    public boolean markShipped(long reservationId, Instant at) {
        return jdbc.sql("""
                UPDATE sales SET shipped_at=:at,recognized_at=:at
                WHERE reservation_id=:reservation AND source_system='SHOP' AND sale_code IS NOT NULL
                    AND confirmed_at IS NOT NULL AND shipped_at IS NULL
                """).param("at", utc(at)).param("reservation", reservationId).update() == 1;
    }

    public void addLine(long saleId, long variantId, SaleLine item) {
        jdbc.sql("""
                INSERT INTO sales_item (sales_id,product_variant_id,external_item_id,sku_code,product_name,
                                        quantity,unit_price,discount_amount,paid_amount)
                VALUES (:sale,:variant,:external,:sku,:name,:quantity,:unit,:discount,:paid)
                """).param("sale", saleId).param("variant", variantId).param("external", item.externalItemId())
                .param("sku", item.skuId()).param("name", item.productName()).param("quantity", item.quantity())
                .param("unit", new BigDecimal(item.unitPrice())).param("discount", new BigDecimal(item.discountAmount()))
                .param("paid", new BigDecimal(item.paidAmount())).update();
    }

    public Optional<Row> byExternal(String source, String externalId) {
        return jdbc.sql(SALE + " WHERE s.source_system=:source AND s.external_transaction_id=:external")
                .param("source", source).param("external", externalId).query(SaleRepository::row).optional();
    }

    // 조회는 토큰의 채널과 장소를 SQL에서 함께 제한한다.
    public Optional<Row> visible(String source, List<String> locations, String externalId, String saleCode) {
        var filter = externalId == null ? "s.sale_code=:id" : "s.external_transaction_id=:id";
        return jdbc.sql(SALE + " WHERE s.source_system=:source AND l.code IN (:locations) AND s.sale_code IS NOT NULL AND " + filter)
                .param("source", source).param("locations", locations).param("id", externalId == null ? saleCode : externalId)
                .query(SaleRepository::row).optional();
    }

    public IntegratedSale response(Row sale) {
        var items = jdbc.sql("""
                SELECT external_item_id,sku_code,product_name,quantity,unit_price,discount_amount,paid_amount
                FROM sales_item WHERE sales_id=:sale ORDER BY external_item_id
                """).param("sale", sale.id()).query((row, index) -> new SaleLine(row.getString("external_item_id"),
                row.getString("sku_code"), row.getString("product_name"), row.getInt("quantity"),
                row.getBigDecimal("unit_price").toPlainString(), row.getBigDecimal("discount_amount").toPlainString(),
                row.getBigDecimal("paid_amount").toPlainString())).list();
        return new IntegratedSale(sale.code(), sale.source(), sale.externalId(), sale.reservationCode(), sale.locationCode(),
                sale.status(), sale.confirmedAt(), sale.recognizedAt(), sale.shippedAt(), items);
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        return new Row(row.getLong("id"), row.getString("sale_code"), row.getString("source_system"),
                row.getString("external_transaction_id"), row.getString("reservation_code"), row.getString("location_code"),
                row.getString("request_hash"), row.getString("status"), instant(row, "confirmed_at"),
                instant(row, "recognized_at"), instant(row, "shipped_at"));
    }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        var value = row.getObject(field, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
