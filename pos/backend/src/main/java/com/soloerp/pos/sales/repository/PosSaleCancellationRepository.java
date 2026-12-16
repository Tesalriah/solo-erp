package com.soloerp.pos.sales.repository;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PosSaleCancellationRepository {
    private final JdbcClient jdbc;

    PosSaleCancellationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Request> byKey(long storeId, String key) {
        return jdbc.sql("""
                SELECT sale_id, reason FROM sale_cancellation_request WHERE store_id = :storeId AND request_key = :key
                """).param("storeId", storeId).param("key", key)
                .query((row, index) -> new Request(row.getLong(1), row.getString(2))).optional();
    }

    public Optional<Request> bySale(long storeId, long saleId) {
        return jdbc.sql("""
                SELECT sale_id, reason FROM sale_cancellation_request WHERE store_id = :storeId AND sale_id = :saleId
                ORDER BY requested_at, request_key LIMIT 1
                """).param("storeId", storeId).param("saleId", saleId)
                .query((row, index) -> new Request(row.getLong(1), row.getString(2))).optional();
    }

    public void register(long storeId, long saleId, String key, String reason) {
        jdbc.sql("""
                INSERT INTO sale_cancellation_request (store_id, request_key, sale_id, reason, requested_at)
                VALUES (:storeId, :key, :saleId, :reason, UTC_TIMESTAMP(6))
                """).param("storeId", storeId).param("key", key).param("saleId", saleId)
                .param("reason", reason, java.sql.Types.VARCHAR).update();
    }

    // 결제와 같은 판매 행을 잠근 상태에서 취소 대기로 바꾼다.
    public void pending(long storeId, long saleId) {
        jdbc.sql("""
                UPDATE sales SET status = 'CANCEL_PENDING', integration_status = 'PENDING'
                WHERE store_id = :storeId AND id = :saleId AND status = 'PENDING_PAYMENT'
                """).param("storeId", storeId).param("saleId", saleId).update();
    }

    public void complete(long storeId, long saleId) {
        jdbc.sql("""
                UPDATE sales SET status = 'CANCELLED', integration_status = 'SUCCEEDED'
                WHERE store_id = :storeId AND id = :saleId AND status = 'CANCEL_PENDING'
                """).param("storeId", storeId).param("saleId", saleId).update();
    }

    public void review(long storeId, long saleId) {
        jdbc.sql("""
                UPDATE sales SET integration_status = 'REQUIRES_REVIEW'
                WHERE store_id = :storeId AND id = :saleId AND status = 'CANCEL_PENDING'
                """).param("storeId", storeId).param("saleId", saleId).update();
    }

    public record Request(long saleId, String reason) {
    }
}
