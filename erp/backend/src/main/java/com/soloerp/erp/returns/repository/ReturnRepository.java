package com.soloerp.erp.returns.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;

import com.soloerp.erp.returns.dto.IntegratedReturn;
import com.soloerp.erp.returns.dto.ReturnRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class ReturnRepository {
    private static final String RETURN = """
            SELECT r.id, r.external_return_id, s.external_transaction_id, r.source_system,
                l.code AS location_code, r.status, r.requested_at, r.inspected_at
            FROM sales_return r JOIN sales s ON s.id = r.sales_id JOIN location l ON l.id = r.location_id
            """;
    private final JdbcClient jdbc;

    ReturnRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 같은 원판매의 반품 접수를 직렬화하여 각 품목의 누적 한도를 함께 검사한다.
    public Optional<Sale> lockSale(String source, String externalId) {
        return jdbc.sql("""
                SELECT s.id, s.location_id, l.code AS location_code, s.external_transaction_id,
                    CASE WHEN s.source_system = 'POS' THEN s.confirmed_at ELSE s.shipped_at END AS eligible_at
                FROM sales s JOIN location l ON l.id = s.location_id
                WHERE s.source_system = :source AND s.external_transaction_id = :external AND s.sale_code IS NOT NULL
                FOR UPDATE OF s
                """).param("source", source).param("external", externalId)
                .query((row, index) -> new Sale(row.getLong("id"), row.getLong("location_id"),
                        row.getString("location_code"), row.getString("external_transaction_id"),
                        instant(row, "eligible_at"))).optional();
    }

    public List<SaleLine> quantities(long saleId) {
        return jdbc.sql("""
                SELECT s.id, s.external_item_id, s.quantity,
                    COALESCE(SUM(CASE WHEN r.status = 'REQUESTED' THEN i.requested_quantity
                        WHEN r.status IN ('INSPECTED', 'REFUND_PENDING', 'REFUNDED') THEN i.normal_quantity + i.defective_quantity
                        ELSE 0 END), 0) AS committed
                FROM sales_item s LEFT JOIN sales_return_item i ON i.sales_item_id = s.id
                    LEFT JOIN sales_return r ON r.id = i.sales_return_id
                WHERE s.sales_id = :sale GROUP BY s.id, s.external_item_id, s.quantity
                """).param("sale", saleId)
                .query((row, index) -> new SaleLine(row.getLong(1), row.getString(2), row.getInt(3), row.getLong(4))).list();
    }

    public long add(Sale sale, String source, ReturnRequest request) {
        var ids = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO sales_return (sales_id, location_id, source_system, external_return_id, status, requested_at)
                VALUES (:sale, :location, :source, :external, 'REQUESTED', :requested)
                """).param("sale", sale.id()).param("location", sale.locationId()).param("source", source)
                .param("external", request.externalReturnId())
                .param("requested", LocalDateTime.ofInstant(request.requestedAt(), ZoneOffset.UTC)).update(ids, "id");
        return ids.getKey().longValue();
    }

    public void addLine(long id, long saleItem, int quantity) {
        jdbc.sql("""
                INSERT INTO sales_return_item (sales_return_id, sales_item_id, requested_quantity)
                VALUES (:id, :item, :quantity)
                """).param("id", id).param("item", saleItem).param("quantity", quantity).update();
    }

    public Optional<Row> byExternal(String source, String external) {
        return jdbc.sql(RETURN + " WHERE r.source_system = :source AND r.external_return_id = :external")
                .param("source", source).param("external", external).query(ReturnRepository::row).optional();
    }

    public Optional<Row> byId(String source, List<String> locations, long id) {
        return jdbc.sql(RETURN + " WHERE r.source_system = :source AND l.code IN (:locations) AND r.id = :id")
                .param("source", source).param("locations", locations).param("id", id)
                .query(ReturnRepository::row).optional();
    }

    public List<Row> staffList(long location, String source, String status, Search page) {
        return jdbc.sql(RETURN + """
                WHERE r.location_id = :location AND (:source IS NULL OR r.source_system = :source)
                    AND (:status IS NULL OR r.status = :status)
                ORDER BY r.requested_at DESC, r.id DESC LIMIT :limit OFFSET :offset
                """).param("location", location).param("source", source, java.sql.Types.VARCHAR)
                .param("status", status, java.sql.Types.VARCHAR).param("limit", page.size() + 1).param("offset", page.offset())
                .query(ReturnRepository::row).list();
    }

    public Optional<Row> staffReturn(long location, long id, boolean lock) {
        return jdbc.sql(RETURN + " WHERE r.location_id = :location AND r.id = :id" + (lock ? " FOR UPDATE OF r" : ""))
                .param("location", location).param("id", id).query(ReturnRepository::row).optional();
    }

    public List<Target> inspectionTargets(long id) {
        return jdbc.sql("""
                SELECT i.id, s.product_variant_id, s.external_item_id, i.requested_quantity
                FROM sales_return_item i JOIN sales_item s ON s.id = i.sales_item_id
                WHERE i.sales_return_id = :id ORDER BY s.product_variant_id, i.id
                """).param("id", id).query((row, index) -> new Target(
                        row.getLong(1), row.getLong(2), row.getString(3), row.getInt(4))).list();
    }

    public void inspectLine(long returnItem, int normal, int defective) {
        jdbc.sql("""
                UPDATE sales_return_item SET normal_quantity = :normal, defective_quantity = :defective WHERE id = :id
                """).param("id", returnItem).param("normal", normal).param("defective", defective).update();
    }

    public Optional<String> inspectionHash(long id) {
        return jdbc.sql("SELECT inspection_hash FROM sales_return WHERE id = :id AND inspection_hash IS NOT NULL")
                .param("id", id).query(String.class).optional();
    }

    public void finishInspection(long id, long employee, String note, String hash, String status) {
        jdbc.sql("""
                UPDATE sales_return SET inspected_by_employee_id = :employee, inspected_at = UTC_TIMESTAMP(6),
                    inspection_note = :note, inspection_hash = :hash, status = :status
                WHERE id = :id
                """).param("id", id).param("employee", employee).param("note", note, java.sql.Types.VARCHAR)
                .param("hash", hash).param("status", status).update();
    }

    public IntegratedReturn detail(Row row) {
        return details(List.of(row)).getFirst();
    }

    // 한 페이지의 반품 품목을 모아 읽어 목록에서 품목 조회를 반복하지 않는다.
    public List<IntegratedReturn> details(List<Row> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        var items = jdbc.sql("""
                SELECT i.sales_return_id, s.external_item_id, i.requested_quantity, i.normal_quantity, i.defective_quantity
                FROM sales_return_item i JOIN sales_item s ON s.id = i.sales_item_id
                WHERE i.sales_return_id IN (:ids) ORDER BY s.external_item_id
                """).param("ids", rows.stream().map(Row::id).toList()).query((line, index) -> new DetailItem(
                        line.getLong(1), new IntegratedReturn.Line(line.getString(2), line.getInt(3),
                                line.getInt(4), line.getInt(5)))).list().stream()
                .collect(Collectors.groupingBy(DetailItem::returnId, Collectors.mapping(DetailItem::detail, Collectors.toList())));
        return rows.stream().map(row -> new IntegratedReturn("RET-" + row.id(), row.externalReturnId(), row.externalTransactionId(),
                row.source(), row.location(), row.status(), row.requestedAt(), row.inspectedAt(),
                items.getOrDefault(row.id(), List.of()))).toList();
    }

    public record Target(long returnItemId, long variantId, String externalItemId, int requestedQuantity) {
    }

    private record DetailItem(long returnId, IntegratedReturn.Line detail) {
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        return new Row(row.getLong("id"), row.getString("external_return_id"), row.getString("external_transaction_id"),
                row.getString("source_system"), row.getString("location_code"), row.getString("status"),
                instant(row, "requested_at"), instant(row, "inspected_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    public record Sale(long id, long locationId, String location, String externalTransactionId, Instant eligibleAt) {
    }

    public record SaleLine(long id, String externalItemId, int quantity, long committed) {
    }

    public record Row(long id, String externalReturnId, String externalTransactionId, String source, String location,
                      String status, Instant requestedAt, Instant inspectedAt) {
    }
}
