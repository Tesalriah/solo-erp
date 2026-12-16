package com.soloerp.erp.inventory.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;

import com.soloerp.erp.inventory.dto.StockHistory;
import com.soloerp.erp.inventory.dto.StockHistory.Amounts;
import com.soloerp.erp.inventory.dto.StockHistoryQuery;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class StockHistoryRepository {
    private final JdbcClient jdbc;

    StockHistoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 직원의 현재 소속 장소를 필수 조건으로 적용하고 선택 필터의 값은 파라미터로 바인딩한다.
    public List<StockHistory> list(long locationId, StockHistoryQuery query) {
        var sql = new StringBuilder("""
                SELECT h.*,v.sku_code,l.code AS location_code FROM inventory_history h
                JOIN inventory i ON i.id=h.inventory_id
                JOIN product_variant v ON v.id=i.product_variant_id
                JOIN location l ON l.id=i.location_id
                WHERE i.location_id=:location
                """);
        var parameters = new HashMap<String, Object>();
        parameters.put("location", locationId);
        if (query.skuId() != null) {
            sql.append(" AND v.sku_code=:sku");
            parameters.put("sku", query.skuId());
        }
        if (query.referenceId() != null) {
            sql.append(" AND h.reference_id=:reference");
            parameters.put("reference", query.referenceId());
        }
        if (query.from() != null) {
            sql.append(" AND h.occurred_at>=:start");
            parameters.put("start", query.from());
        }
        if (query.to() != null) {
            sql.append(" AND h.occurred_at<=:end");
            parameters.put("end", query.to());
        }
        sql.append(" ORDER BY h.occurred_at DESC,h.id DESC LIMIT :limit OFFSET :offset");
        return jdbc.sql(sql.toString()).params(parameters).param("limit", query.page().size() + 1)
                .param("offset", query.page().offset()).query(StockHistoryRepository::history).list();
    }

    public void record(long inventoryId, String event, String reservationId, int reservedDelta) {
        record(inventoryId, event, reservationId, 0, reservedDelta);
    }

    public void record(long inventoryId, String event, String referenceId, int onHandDelta, int reservedDelta) {
        record(inventoryId, event, referenceId, onHandDelta, reservedDelta, null);
    }

    public void record(long inventoryId, String event, String referenceId, int onHandDelta, int reservedDelta, Long employeeId) {
        record(inventoryId, event, referenceId, onHandDelta, reservedDelta, 0, employeeId);
    }

    // 정상·예약·불량의 변경량으로 같은 재고 행에서 이전과 이후 수량을 기록한다.
    public void record(long inventoryId, String event, String referenceId, int onHandDelta, int reservedDelta,
                       int defectiveDelta, Long employeeId) {
        jdbc.sql("""
                INSERT INTO inventory_history (inventory_id,event_type,reference_id,actor_employee_id,occurred_at,
                    on_hand_before,on_hand_after,reserved_before,reserved_after,defective_before,defective_after)
                SELECT i.id,:event,:reference,:employee,UTC_TIMESTAMP(6),
                    CAST(i.on_hand_quantity AS SIGNED) - :onHandDelta,i.on_hand_quantity,
                    CAST(i.reserved_quantity AS SIGNED) - :delta,i.reserved_quantity,CAST(i.defective_quantity AS SIGNED) - :defectiveDelta,i.defective_quantity
                FROM inventory i WHERE i.id=:id
                """).param("id", inventoryId).param("event", event).param("reference", referenceId)
                .param("onHandDelta", onHandDelta).param("delta", reservedDelta).param("defectiveDelta", defectiveDelta).param("employee", employeeId).update();
    }

    private static StockHistory history(ResultSet row, int index) throws SQLException {
        var before = new Amounts(row.getInt("on_hand_before"), row.getInt("reserved_before"), row.getInt("defective_before"));
        var after = new Amounts(row.getInt("on_hand_after"), row.getInt("reserved_after"), row.getInt("defective_after"));
        return new StockHistory(Long.toString(row.getLong("id")), row.getString("sku_code"), row.getString("location_code"),
                row.getString("event_type"), row.getString("reference_id"),
                row.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), before, after);
    }
}
