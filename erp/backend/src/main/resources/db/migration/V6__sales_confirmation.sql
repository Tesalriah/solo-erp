-- 기존 판매 원장을 유지하고 연동 확정 거래의 식별자와 결제 스냅샷을 추가한다.
ALTER TABLE sales
    ADD COLUMN sale_code VARCHAR(64) NULL,
    ADD COLUMN payment_id VARCHAR(64) NULL,
    ADD COLUMN paid_at DATETIME(6) NULL,
    ADD COLUMN confirmed_at DATETIME(6) NULL,
    ADD COLUMN shipped_at DATETIME(6) NULL,
    ADD COLUMN request_hash CHAR(64) NULL,
    ADD UNIQUE KEY uk_sales_2 (sale_code);
