package com.soloerp.pos.sales.repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleSearch;

import com.soloerp.pos.web.PosApiProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PosSaleRepository {
    private static final String STORE_SALES = """
            SELECT id, external_transaction_id, store_id, status, integration_status, completed_at
            FROM sales WHERE store_id = :storeId
                AND (erp_reservation_id IS NOT NULL
                    OR NOT EXISTS (SELECT 1 FROM sale_creation_key k WHERE k.sale_id = sales.id))
            """;

    private final JdbcClient jdbc;

    PosSaleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 판매를 기록한 직원의 현재 소속과 관계없이 당시 판매 매장으로 조회 범위를 제한한다.
    public List<SaleRow> list(long storeId, PosSaleSearch search) {
        var sql = new StringBuilder(STORE_SALES);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("storeId", storeId);
        if (search.clientSaleId() != null) {
            sql.append(" AND external_transaction_id = :clientSaleId");
            parameters.put("clientSaleId", search.clientSaleId());
        }
        if (search.status() != null) {
            sql.append(" AND status = :status");
            parameters.put("status", search.status().name());
        }
        if (search.integrationStatus() != null) {
            sql.append(" AND integration_status = :integrationStatus");
            parameters.put("integrationStatus", search.integrationStatus().name());
        }
        if (search.from() != null) {
            sql.append(" AND created_at >= :from");
            parameters.put("from", LocalDateTime.ofInstant(search.from(), ZoneOffset.UTC));
        }
        if (search.to() != null) {
            sql.append(" AND created_at <= :to");
            parameters.put("to", LocalDateTime.ofInstant(search.to(), ZoneOffset.UTC));
        }
        return rows(jdbc.sql(sql + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(parameters).param("limit", search.size() + 1).param("offset", search.offset())).list();
    }

    // 같은 판매의 결제 및 취소 전이는 이 판매 행을 잠근 뒤 확인한다.
    public WriteSale lockForWrite(long storeId, long saleId) {
        return jdbc.sql("""
                SELECT s.external_transaction_id, s.erp_reservation_id, s.status,
                    (SELECT k.erp_location_code FROM sale_creation_key k WHERE k.sale_id = s.id LIMIT 1) AS reserved_location
                FROM sales s WHERE s.id = :saleId AND s.store_id = :storeId
                AND (s.erp_reservation_id IS NOT NULL
                    OR NOT EXISTS (SELECT 1 FROM sale_creation_key k WHERE k.sale_id = s.id))
                FOR UPDATE
                """).param("saleId", saleId).param("storeId", storeId)
                .query((row, index) -> new WriteSale(row.getString(1), row.getString(2), row.getString(3), row.getString(4)))
                .optional().orElseThrow(PosApiProblem.SALE_NOT_FOUND::exception);
    }

    public Optional<SaleRow> detail(long storeId, long saleId) {
        return rows(jdbc.sql(STORE_SALES + " AND id = :saleId").param("storeId", storeId).param("saleId", saleId))
                .optional();
    }

    // 매장의 판매 품목을 한 번에 읽어 판매 건수만큼 추가 쿼리가 실행되는 것을 피한다.
    public List<LineRow> lines(long storeId, List<Long> saleIds) {
        if (saleIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT i.sales_id, i.external_item_id, i.sku_code, i.product_name, i.quantity,
                    i.unit_price, i.discount_amount, i.paid_amount
                FROM sales_item i JOIN sales s ON s.id = i.sales_id
                WHERE s.store_id = :storeId AND i.sales_id IN (:saleIds)
                ORDER BY i.id
                """).param("storeId", storeId).param("saleIds", saleIds)
                .query((row, number) -> new LineRow(row.getLong("sales_id"), new PosSale.Line(
                        row.getString("external_item_id"), row.getString("sku_code"), row.getString("product_name"),
                        row.getInt("quantity"), row.getBigDecimal("unit_price").toPlainString(),
                        row.getBigDecimal("discount_amount").toPlainString(), row.getBigDecimal("paid_amount").toPlainString())))
                .list();
    }

    private static JdbcClient.MappedQuerySpec<SaleRow> rows(JdbcClient.StatementSpec statement) {
        return statement.query((row, number) -> {
            var completedAt = row.getObject("completed_at", LocalDateTime.class);
            return new SaleRow(row.getLong("id"), row.getString("external_transaction_id"), row.getLong("store_id"),
                    row.getString("status"), row.getString("integration_status"),
                    completedAt == null ? null : completedAt.toInstant(ZoneOffset.UTC));
        });
    }

    public record SaleRow(long id, String clientSaleId, long storeId, String status, String integrationStatus,
                          Instant completedAt) {
        public PosSale withLines(List<PosSale.Line> lines) {
            return new PosSale(Long.toString(id), clientSaleId, Long.toString(storeId), status, integrationStatus,
                    completedAt, lines);
        }
    }

    public record WriteSale(String transactionId, String reservationId, String status, String reservationLocation) {
    }

    public record LineRow(long saleId, PosSale.Line line) {
    }
}
