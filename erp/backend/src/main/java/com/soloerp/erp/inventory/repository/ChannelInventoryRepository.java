package com.soloerp.erp.inventory.repository;

import java.util.List;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.inventory.dto.ChannelStock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ChannelInventoryRepository {
    private final JdbcClient jdbc;

    ChannelInventoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<ChannelStock> list(String location, String skuId, Search page) {
        // 활성 장소와 판매 가능한 상품만 채널에 반환한다. 예약 보류와 가용수량을 같은 행에서 읽는다.
        String sql = """
                SELECT v.sku_code, l.code AS location_code,
                       i.on_hand_quantity - i.reserved_quantity AS available_quantity,
                       (i.on_hand_quantity > i.reserved_quantity AND NOT i.reservation_on_hold) AS reservation_available
                FROM inventory i
                JOIN location l ON l.id = i.location_id
                JOIN product_variant v ON v.id = i.product_variant_id
                JOIN product p ON p.id = v.product_id
                WHERE l.code = :location AND l.active = true AND v.active = true AND p.active = true
                """;
        if (skuId != null) {
            sql += " AND v.sku_code = :skuId";
        }
        var query = jdbc.sql(sql + " ORDER BY v.sku_code, i.id LIMIT :limit OFFSET :offset")
                .param("location", location).param("limit", page.size() + 1).param("offset", page.offset());
        if (skuId != null) {
            query.param("skuId", skuId);
        }
        return query.query((row, index) -> new ChannelStock(row.getString("sku_code"), row.getString("location_code"),
                row.getInt("available_quantity"), row.getBoolean("reservation_available"))).list();
    }
}
