package com.soloerp.erp.inventory.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import com.soloerp.erp.inventory.dto.InventoryQuery;
import com.soloerp.erp.inventory.dto.StaffStock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class StaffInventoryRepository {
    // 보유재고는 정상 수량이다. 불량은 가용재고 산식에 포함하지 않는다.
    private static final String STOCK = """
            SELECT v.sku_code, l.code AS location_code, i.on_hand_quantity, i.reserved_quantity,
                   i.on_hand_quantity - i.reserved_quantity AS available_quantity,
                   i.defective_quantity, i.safety_stock_quantity, i.reservation_on_hold
            FROM inventory i
            JOIN product_variant v ON v.id = i.product_variant_id
            JOIN location l ON l.id = i.location_id
            WHERE i.location_id = :assignedLocationId
            """;

    private final JdbcClient jdbc;

    StaffInventoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Assignment(long locationId, String code) {
    }

    // 로그인 당시 저장된 소속 대신 현재 권한과 담당 장소를 함께 조회한다.
    public Optional<Assignment> assignment(long employeeId, String... permissions) {
        return assignment(employeeId, permissions.length, permissions);
    }

    public Optional<Assignment> assignment(long employeeId, int minimum, String... permissions) {
        return jdbc.sql("""
                SELECT l.id, l.code
                FROM employee e
                JOIN user_account u ON u.employee_id = e.id
                JOIN location l ON l.id = e.location_id
                JOIN employee_role er ON er.employee_id = e.id
                JOIN role_permission rp ON rp.role_id = er.role_id
                JOIN permission p ON p.id = rp.permission_id
                WHERE e.id = :employeeId AND e.employment_status = 'ACTIVE'
                      AND u.active = true AND p.code IN (:permissions)
                GROUP BY l.id, l.code
                HAVING COUNT(DISTINCT p.code) >= :permissionCount
                """).param("employeeId", employeeId).param("permissions", List.of(permissions)).param("permissionCount", minimum)
                .query((row, index) -> new Assignment(row.getLong("id"), row.getString("code"))).optional();
    }

    public List<StaffStock> list(long assignedLocationId, InventoryQuery input) {
        String sql = STOCK;
        if (input.skuId() != null) {
            sql += " AND v.sku_code = :skuId";
        }
        if (input.lowStockOnly()) {
            sql += " AND i.on_hand_quantity - i.reserved_quantity < i.safety_stock_quantity";
        }

        // SKU 코드와 고유 ID의 순서를 고정하고 다음 페이지를 판별할 행을 추가로 읽는다.
        var page = input.page();
        var query = jdbc.sql(sql + " ORDER BY v.sku_code, i.id LIMIT :limit OFFSET :offset")
                .param("assignedLocationId", assignedLocationId).param("limit", page.size() + 1).param("offset", page.offset());
        if (input.skuId() != null) {
            query.param("skuId", input.skuId());
        }
        return query.query(StaffInventoryRepository::stock).list();
    }

    public Optional<StaffStock> detail(long assignedLocationId, String skuId) {
        return jdbc.sql(STOCK + " AND v.sku_code = :skuId")
                .param("assignedLocationId", assignedLocationId).param("skuId", skuId)
                .query(StaffInventoryRepository::stock).optional();
    }

    public record SafetyStockRow(long id, int quantity) {
    }

    // 같은 장소·SKU 행을 잠가 변경 전 수량과 감사 기록의 순서를 일치시킨다.
    public Optional<SafetyStockRow> lockSafetyStock(long assignedLocationId, String skuId) {
        return jdbc.sql("""
                SELECT i.id, i.safety_stock_quantity
                FROM inventory i JOIN product_variant v ON v.id = i.product_variant_id
                WHERE i.location_id = :assignedLocationId AND v.sku_code = :skuId
                FOR UPDATE
                """).param("assignedLocationId", assignedLocationId).param("skuId", skuId)
                .query((row, index) -> new SafetyStockRow(row.getLong("id"), row.getInt("safety_stock_quantity"))).optional();
    }

    public void updateSafetyStock(long inventoryId, int quantity) {
        jdbc.sql("UPDATE inventory SET safety_stock_quantity = :quantity WHERE id = :id")
                .param("quantity", quantity).param("id", inventoryId).update();
    }

    private static StaffStock stock(ResultSet row, int index) throws SQLException {
        return new StaffStock(row.getString("sku_code"), row.getString("location_code"),
                row.getInt("on_hand_quantity"), row.getInt("reserved_quantity"), row.getInt("available_quantity"),
                row.getInt("defective_quantity"), row.getInt("safety_stock_quantity"), row.getBoolean("reservation_on_hold"));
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

    // 정상 재고와 불량 재고를 한 문장에서 갱신하고 예약 수량은 보존한다.
    public boolean addReturned(long inventory, int normal, int defective) {
        return jdbc.sql("""
                UPDATE inventory SET on_hand_quantity = on_hand_quantity + :normal,
                    defective_quantity = defective_quantity + :defective
                WHERE id = :id AND on_hand_quantity <= 2147483647 - :normal
                    AND defective_quantity <= 2147483647 - :defective
                """).param("id", inventory).param("normal", normal).param("defective", defective).update() == 1;
    }

    public boolean addOnHand(long inventory, int quantity) {
        return jdbc.sql("""
                UPDATE inventory SET on_hand_quantity=on_hand_quantity+:quantity
                WHERE id=:inventory AND on_hand_quantity<=2147483647-:quantity
                """).param("inventory", inventory).param("quantity", quantity).update() == 1;
    }

}
