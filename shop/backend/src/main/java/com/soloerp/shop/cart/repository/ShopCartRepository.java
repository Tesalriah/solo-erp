package com.soloerp.shop.cart.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopCartRepository {
    private final JdbcClient jdbc;

    ShopCartRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 유지된 장바구니 행을 먼저 잠가 동일 회원의 수량 설정·삭제·품목 한도를 직렬화한다.
    public long lock(long member) {
        jdbc.sql("""
                INSERT INTO cart (member_id, updated_at) VALUES (:member, UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE member_id = member_id
                """).param("member", member).update();
        return jdbc.sql("SELECT id FROM cart WHERE member_id = :member FOR UPDATE")
                .param("member", member).query(Long.class).single();
    }

    public State read(long member) {
        var rows = jdbc.sql("""
                SELECT c.updated_at, i.sku_code, i.quantity, i.product_name, i.unit_price
                FROM cart c LEFT JOIN cart_item i ON i.cart_id = c.id
                WHERE c.member_id = :member ORDER BY i.id
                """).param("member", member).query((row, index) -> new Snapshot(
                        row.getTimestamp("updated_at").toInstant(), row.getString("sku_code"),
                        row.getInt("quantity"), row.getString("product_name"), row.getBigDecimal("unit_price"))).list();
        if (rows.isEmpty()) {
            return new State(null, List.of());
        }
        return new State(rows.getFirst().updatedAt(), rows.stream().filter(row -> row.sku() != null)
                .map(row -> new Item(row.sku(), row.quantity(), row.name(), row.price())).toList());
    }

    public void put(long cartId, Item item) {
        jdbc.sql("""
                INSERT INTO cart_item (cart_id, sku_code, quantity, product_name, unit_price)
                VALUES (:cart, :sku, :quantity, :name, :price)
                ON DUPLICATE KEY UPDATE quantity = :quantity, product_name = :name, unit_price = :price
                """).param("cart", cartId).param("sku", item.sku()).param("quantity", item.quantity())
                .param("name", item.name()).param("price", item.price()).update();
        touch(cartId);
    }

    public void remove(long cartId, String sku) {
        int removed = jdbc.sql("DELETE FROM cart_item WHERE cart_id = :cart AND sku_code = :sku")
                .param("cart", cartId).param("sku", sku).update();
        if (removed > 0) {
            touch(cartId);
        }
    }

    private void touch(long cartId) {
        jdbc.sql("UPDATE cart SET updated_at = UTC_TIMESTAMP(6) WHERE id = :cart").param("cart", cartId).update();
    }

    /** 현재 상품이 비활성화되면 삭제할 수 있도록 마지막 카탈로그 표시 정보를 보존한다. */
    public record Item(String sku, int quantity, String name, BigDecimal price) {
    }

    public record State(Instant updatedAt, List<Item> items) {
    }

    private record Snapshot(Instant updatedAt, String sku, int quantity, String name, BigDecimal price) {
    }
}