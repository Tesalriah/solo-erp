-- 기존 확정 주문도 배포 직후 확인할 수 있도록 다음 조회 시각을 NULL로 시작한다.
ALTER TABLE orders
    ADD COLUMN shipment_next_check_at DATETIME(6) NULL,
    ADD KEY ix_orders_shipment_check (status, shipment_next_check_at, id);
