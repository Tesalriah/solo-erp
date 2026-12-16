package com.soloerp.erp.idempotency.repository;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OperationMemos {
    private final JdbcClient jdbc;

    OperationMemos(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Memo(String hash, String result) {
    }

    // 동일 멱등 키는 DB 유일 키와 잠금으로 한 트랜잭션씩 처리한다.
    public Memo lockMemo(String source, String operation, String key, String hash) {
        jdbc.sql("""
                INSERT INTO idempotency_record (source_system, operation, idempotency_key, request_hash, status, created_at)
                VALUES (:source, :operation, :key, :hash, 'PROCESSING', UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE id=id
                """).param("source", source).param("operation", operation).param("key", key).param("hash", hash).update();
        return jdbc.sql("""
                SELECT request_hash, result_body FROM idempotency_record
                WHERE source_system=:source AND operation=:operation AND idempotency_key=:key FOR UPDATE
                """).param("source", source).param("operation", operation).param("key", key)
                .query((r, n) -> new Memo(r.getString("request_hash"), r.getString("result_body"))).single();
    }

    public void complete(String source, String operation, String key, int status, String result) {
        jdbc.sql("""
                UPDATE idempotency_record SET status='COMPLETED', result_code=:status,
                    result_body=:result, completed_at=UTC_TIMESTAMP(6)
                WHERE source_system=:source AND operation=:operation AND idempotency_key=:key
                """).param("status", status).param("result", result).param("source", source)
                .param("operation", operation).param("key", key).update();
    }

    // 검증 결과로 상태만 보류한 경우 다음 승인 재시도를 위해 완료되지 않은 키를 지운다.
    public void abandon(String source, String operation, String key) {
        jdbc.sql("""
                DELETE FROM idempotency_record WHERE source_system=:source AND operation=:operation
                    AND idempotency_key=:key AND status='PROCESSING'
                """).param("source", source).param("operation", operation).param("key", key).update();
    }

    public void purgeMemos() {
        jdbc.sql("""
                DELETE FROM idempotency_record WHERE operation IN ('RESERVATION_CREATE','RESERVATION_RELEASE','SALE_CONFIRM','RETURN_CREATE','RETURN_INSPECT','REFUND_CONFIRM','SHIPMENT_CONFIRM','PURCHASE_CREATE','PURCHASE_ACTION','RECEIPT_CONFIRM','TRANSFER_REQUEST','TRANSFER_DECISION','TRANSFER_DISPATCH','TRANSFER_ARRIVAL','TRANSFER_EXCEPTION_REQUEST','TRANSFER_EXCEPTION_DECISION','STOCK_COUNT_CREATE','STOCK_COUNT_DECISION')
                AND completed_at < UTC_TIMESTAMP(6) - INTERVAL 7 DAY ORDER BY completed_at LIMIT 300
                """).update();
    }
}
