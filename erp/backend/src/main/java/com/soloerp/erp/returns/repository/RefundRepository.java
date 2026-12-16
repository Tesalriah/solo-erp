package com.soloerp.erp.returns.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.returns.dto.IntegratedRefund;
import com.soloerp.erp.returns.dto.RefundConfirmation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class RefundRepository {
    private static final String SELECT = """
            SELECT id, sales_return_id, external_refund_id, completed_at FROM sales_return_refund
            """;
    private final JdbcClient jdbc;

    RefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Row> byExternal(String source, String reference) {
        return jdbc.sql(SELECT + " WHERE source_system = :source AND external_refund_id = :reference")
                .param("source", source).param("reference", reference).query(RefundRepository::row).optional();
    }

    public List<Row> list(long returnId, String source, String reference, Search page) {
        return jdbc.sql(SELECT + """
                WHERE sales_return_id = :id AND source_system = :source
                    AND (:reference IS NULL OR external_refund_id = :reference)
                ORDER BY completed_at DESC, id DESC LIMIT :limit OFFSET :offset
                """).param("id", returnId).param("source", source)
                .param("reference", reference, java.sql.Types.VARCHAR).param("limit", page.size() + 1)
                .param("offset", page.offset()).query(RefundRepository::row).list();
    }

    // 원판매의 동일 품목에 걸친 모든 기존 완료 환불 금액을 조회한다.
    public List<Target> targets(long returnId) {
        return jdbc.sql("""
                SELECT i.id, s.external_item_id, s.paid_amount,
                    EXISTS (SELECT 1 FROM sales_return_refund_item own WHERE own.sales_return_item_id = i.id) AS refunded,
                    COALESCE((SELECT SUM(p.amount) FROM sales_return_refund_item p
                        JOIN sales_return_item r ON r.id = p.sales_return_item_id WHERE r.sales_item_id = s.id), 0) AS spent
                FROM sales_return_item i JOIN sales_item s ON s.id = i.sales_item_id
                WHERE i.sales_return_id = :id AND i.normal_quantity + i.defective_quantity > 0
                """).param("id", returnId)
                .query((row, index) -> new Target(row.getLong(1), row.getString(2).toUpperCase(Locale.ROOT),
                        row.getBigDecimal(3), row.getBoolean(4), row.getBigDecimal(5))).list();
    }

    public Row add(long returnId, String source, RefundConfirmation input) {
        var ids = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO sales_return_refund (sales_return_id, source_system, external_refund_id, completed_at)
                VALUES (:id, :source, :reference, :completed)
                """).param("id", returnId).param("source", source).param("reference", input.externalRefundId())
                .param("completed", LocalDateTime.ofInstant(input.completedAt(), ZoneOffset.UTC)).update(ids, "id");
        return new Row(ids.getKey().longValue(), returnId, input.externalRefundId(), input.completedAt());
    }

    public void addLine(long refund, long item, BigDecimal amount) {
        jdbc.sql("""
                INSERT INTO sales_return_refund_item (refund_id, sales_return_item_id, amount)
                VALUES (:refund, :item, :amount)
                """).param("refund", refund).param("item", item).param("amount", amount).update();
    }

    public boolean hasOutstanding(long returnId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM sales_return_item i WHERE i.sales_return_id = :id
                    AND i.normal_quantity + i.defective_quantity > 0
                    AND NOT EXISTS (SELECT 1 FROM sales_return_refund_item f WHERE f.sales_return_item_id = i.id))
                """).param("id", returnId).query(Boolean.class).single();
    }

    public void updateReturn(long id, String state) {
        jdbc.sql("UPDATE sales_return SET status = :state WHERE id = :id").param("id", id).param("state", state).update();
    }

    public List<IntegratedRefund> details(List<Row> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        var items = jdbc.sql("""
                SELECT f.refund_id,s.external_item_id,f.amount FROM sales_return_refund_item f
                JOIN sales_return_item i ON i.id = f.sales_return_item_id JOIN sales_item s ON s.id = i.sales_item_id
                WHERE f.refund_id IN (:ids) ORDER BY s.external_item_id
                """).param("ids", rows.stream().map(Row::id).toList())
                .query((row, index) -> new Detail(row.getLong(1),
                        new RefundConfirmation.Line(row.getString(2), row.getBigDecimal(3).toPlainString())))
                .list().stream().collect(Collectors.groupingBy(Detail::refundId,
                        Collectors.mapping(Detail::line, Collectors.toList())));
        return rows.stream().map(row -> new IntegratedRefund("REF-" + row.id(), row.reference(), "RET-" + row.returnId(),
                row.completedAt(), items.getOrDefault(row.id(), List.of()))).toList();
    }

    private static Row row(ResultSet row, int n) throws SQLException {
        return new Row(row.getLong("id"), row.getLong("sales_return_id"), row.getString("external_refund_id"),
                row.getObject("completed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }

    public record Target(long itemId, String externalItemId, BigDecimal paid, boolean refunded, BigDecimal spent) {
    }

    public record Row(long id, long returnId, String reference, Instant completedAt) {
    }

    private record Detail(long refundId, RefundConfirmation.Line line) {
    }
}
