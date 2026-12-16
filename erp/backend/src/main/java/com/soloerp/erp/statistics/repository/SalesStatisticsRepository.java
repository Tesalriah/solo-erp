package com.soloerp.erp.statistics.repository;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;

import com.soloerp.erp.statistics.dto.SalesStatistics.Bucket;
import com.soloerp.erp.statistics.dto.SalesStatisticsQuery;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SalesStatisticsRepository {
    private static final String DIMENSIONS = """
                JOIN location l ON l.id=s.location_id
                JOIN product_variant v ON v.id=i.product_variant_id
                JOIN product p ON p.id=v.product_id
            """;
    private static final String FILTERS = """
                AND (:source IS NULL OR s.source_system=:source)
                AND (:location IS NULL OR l.code=:location)
                AND (:sku IS NULL OR i.sku_code=:sku)
                AND (:category IS NULL OR p.category_id=:category)
            """;
    private final JdbcClient jdbc;

    SalesStatisticsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 판매와 환불을 이벤트 행으로 따로 집계해 여러 환불이 연결된 판매도 한 번만 더한다.
    public List<Bucket> aggregate(SalesStatisticsQuery query) {
        return jdbc.sql("""
                WITH events AS (
                    SELECT s.recognized_at AS event_at,s.source_system,l.code AS location_code,
                        i.sku_code,p.category_id,i.quantity AS sold,i.unit_price*i.quantity AS gross,
                        i.discount_amount AS discount,0 AS refund
                    FROM sales s JOIN sales_item i ON i.sales_id=s.id
                """ + DIMENSIONS + """
                    WHERE s.recognized_at>=:start AND s.recognized_at<:end
                """ + FILTERS + """
                    UNION ALL
                    SELECT f.completed_at,s.source_system,l.code,i.sku_code,p.category_id,0,0,0,ri.amount
                    FROM sales_return_refund f JOIN sales_return_refund_item ri ON ri.refund_id=f.id
                    JOIN sales_return_item r ON r.id=ri.sales_return_item_id
                    JOIN sales_item i ON i.id=r.sales_item_id JOIN sales s ON s.id=i.sales_id
                """ + DIMENSIONS + """
                    WHERE f.completed_at>=:start AND f.completed_at<:end AND s.recognized_at IS NOT NULL
                """ + FILTERS + """
                )
                SELECT DATE(TIMESTAMPADD(HOUR,9,event_at)) AS business_date,
                    CASE WHEN :bucket='CHANNEL' THEN source_system END AS bucket_source,
                    CASE WHEN :bucket='LOCATION' THEN location_code END AS bucket_location,
                    CASE WHEN :bucket='SKU' THEN sku_code END AS bucket_sku,
                    CASE WHEN :bucket='CATEGORY' THEN category_id END AS bucket_category,
                    SUM(sold) AS sold_quantity,SUM(gross) AS gross_amount,SUM(discount) AS discount_amount,
                    SUM(refund) AS refund_amount,SUM(gross)-SUM(discount)-SUM(refund) AS net_amount
                FROM events
                GROUP BY business_date,bucket_source,bucket_location,bucket_sku,bucket_category
                ORDER BY business_date,bucket_source,bucket_location,bucket_sku,bucket_category
                """).param("start", query.startUtc()).param("end", query.endUtc())
                .param("source", query.source(), Types.VARCHAR).param("location", query.location(), Types.VARCHAR)
                .param("sku", query.sku(), Types.VARCHAR).param("category", query.category(), Types.BIGINT)
                .param("bucket", query.bucket().name()).query((row, index) -> new Bucket(
                        row.getObject("business_date", LocalDate.class), row.getString("bucket_source"),
                        row.getString("bucket_location"), row.getString("bucket_sku"), row.getString("bucket_category"),
                        row.getLong("sold_quantity"), row.getBigDecimal("gross_amount").toPlainString(),
                        row.getBigDecimal("discount_amount").toPlainString(), row.getBigDecimal("refund_amount").toPlainString(),
                        row.getBigDecimal("net_amount").toPlainString())).list();
    }
}
