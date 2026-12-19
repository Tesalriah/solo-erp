package com.soloerp.shop.order.repository;

import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopCancellationRepository {
    private final JdbcClient jdbc;

    ShopCancellationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Request> byKey(long member, String key) {
        return jdbc.sql("""
                SELECT order_id,reason FROM shop_order_cancellation_request WHERE member_id=:member AND request_key=:key
                """).param("member", member).param("key", key.getBytes(StandardCharsets.UTF_8))
                .query((row, index) -> new Request(row.getLong(1), row.getString(2))).optional();
    }

    // 같은 주문 행을 잠근 상태에서 이미 등록된 취소 원인을 확인한다.
    public Optional<Request> byOrder(long order) {
        return jdbc.sql("""
                SELECT order_id,reason FROM shop_order_cancellation_request WHERE order_id=:order LIMIT 1
                """).param("order", order).query((row, index) -> new Request(row.getLong(1), row.getString(2))).optional();
    }

    public void bind(long member, String key, long order, String reason) {
        jdbc.sql("""
                INSERT INTO shop_order_cancellation_request(member_id,request_key,order_id,reason,requested_at)
                VALUES(:member,:key,:order,:reason,UTC_TIMESTAMP(6))
                """).param("member", member).param("key", key.getBytes(StandardCharsets.UTF_8))
                .param("order", order).param("reason", reason, Types.VARCHAR).update();
    }

    public record Request(long order, String reason) {
    }
}
