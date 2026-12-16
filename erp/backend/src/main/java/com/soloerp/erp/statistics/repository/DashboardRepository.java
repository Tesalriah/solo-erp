package com.soloerp.erp.statistics.repository;

import java.sql.Types;
import java.time.LocalDate;

import com.soloerp.erp.statistics.dto.Dashboard;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DashboardRepository {
    private final JdbcClient jdbc;

    DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean exists(String code) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM location WHERE code=:code)")
                .param("code", code).query(Boolean.class).single();
    }

    // 실재고·이동·승인·연동 원장을 각각 집계하여 한 SQL 문장에서 같은 시점의 수치를 읽는다.
    public Dashboard snapshot(LocalDate today, String place) {
        return jdbc.sql("""
                WITH scope AS (SELECT id FROM location WHERE :place IS NULL OR code=:place),
                stock AS (
                    SELECT COALESCE(SUM(i.on_hand_quantity),0) AS on_hand,
                        COALESCE(SUM(i.reserved_quantity),0) AS reserved,
                        COALESCE(SUM(i.defective_quantity),0) AS defective,
                        COUNT(CASE WHEN i.on_hand_quantity-i.reserved_quantity<i.safety_stock_quantity THEN 1 END) AS low_stock
                    FROM inventory i JOIN scope s ON s.id=i.location_id
                ),
                transit AS (
                    SELECT COALESCE(SUM(i.shipped_quantity-i.received_quantity-i.approved_loss_quantity),0) AS quantity
                    FROM stock_transfer_item i JOIN stock_transfer t ON t.id=i.stock_transfer_id
                    JOIN scope s ON s.id=t.destination_location_id
                    WHERE t.status IN ('IN_TRANSIT','EXCEPTION')
                ),
                latest_integration AS (
                    SELECT log.result,
                        ROW_NUMBER() OVER (PARTITION BY log.integration_client_id,log.operation,
                            COALESCE(log.transaction_id,log.request_id,log.trace_id)
                            ORDER BY log.occurred_at DESC,log.id DESC) AS attempt
                    FROM integration_log log LEFT JOIN integration_client c ON c.id=log.integration_client_id
                    WHERE :place IS NULL OR EXISTS (
                        SELECT 1 FROM scope s WHERE s.id=(
                            SELECT MIN(r.location_id) FROM inventory_reservation r
                            WHERE r.source_system=c.source_system AND r.external_transaction_id=log.transaction_id
                            HAVING MIN(r.location_id)=MAX(r.location_id)
                        )
                    )
                )
                SELECT stock.on_hand,stock.reserved,transit.quantity,stock.defective,stock.low_stock,
                    (SELECT COUNT(*) FROM stock_count c JOIN scope s ON s.id=c.location_id
                        WHERE c.status IN ('PENDING_APPROVAL','ON_HOLD'))
                    + (SELECT COUNT(*) FROM stock_transfer t JOIN scope s ON s.id=t.source_location_id
                        WHERE t.status='REQUESTED')
                    + (SELECT COUNT(*) FROM stock_transfer_exception e JOIN stock_transfer t ON t.id=e.transfer_id
                        JOIN scope s ON s.id=t.destination_location_id WHERE e.status='PENDING_APPROVAL')
                    + (SELECT COUNT(*) FROM purchase_order WHERE :place IS NULL AND status='SUBMITTED') AS pending,
                    (SELECT COUNT(*) FROM latest_integration WHERE attempt=1
                        AND result IN ('RETRY_PENDING','REQUIRES_REVIEW')) AS open_issues
                FROM stock CROSS JOIN transit
                """).param("place", place, Types.VARCHAR)
                .query((row, index) -> {
                    long onHand = row.getLong("on_hand");
                    long inTransit = row.getLong("quantity");
                    return new Dashboard(today, onHand, row.getLong("reserved"), inTransit, row.getLong("defective"),
                            onHand + inTransit, row.getLong("low_stock"), row.getLong("pending"), row.getLong("open_issues"));
                }).single();
    }
}
