ALTER TABLE sales_return
    ADD COLUMN refund_integration_status VARCHAR(32) NULL,
    ADD COLUMN refund_next_check_at DATETIME(6) NULL,
    ADD KEY ix_pos_return_refund_check (status, refund_next_check_at, id);

ALTER TABLE sales_return_item
    ADD COLUMN erp_refunded_amount DECIMAL(15,0) NULL;

ALTER TABLE refund
    ADD COLUMN erp_refund_reference VARCHAR(64) NULL,
    ADD UNIQUE KEY uk_pos_refund_erp_reference (erp_refund_reference);
