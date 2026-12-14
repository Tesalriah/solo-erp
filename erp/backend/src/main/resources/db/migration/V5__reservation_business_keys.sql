-- 서비스 자격증명에 예약 업무의 채널을 명시한다.
ALTER TABLE integration_client ADD COLUMN source_system VARCHAR(32) NULL,
    ADD CONSTRAINT ck_client_source_system CHECK (source_system IN ('POS', 'SHOP'));

-- 멱등 키 보관 기간이 끝나도 동일한 업무 요청의 예약을 다시 만들지 않는다.
ALTER TABLE inventory_reservation
    ADD COLUMN reservation_request_id VARCHAR(64) NULL,
    ADD COLUMN request_hash CHAR(64) NULL,
    ADD COLUMN active_external_transaction_id VARCHAR(64) GENERATED ALWAYS AS (
        CASE WHEN status IN ('ACTIVE', 'CONFIRMED') THEN external_transaction_id ELSE NULL END
    ) STORED,
    ADD UNIQUE KEY uk_reservation_request (source_system, reservation_request_id),
    ADD UNIQUE KEY uk_reservation_active_transaction (source_system, active_external_transaction_id);

-- 멱등 키는 대소문자를 포함한 값 자체로 비교한다.
ALTER TABLE idempotency_record MODIFY COLUMN idempotency_key VARCHAR(64)
    CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;
