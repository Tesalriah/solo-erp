-- 기존 완료 주문의 채널 거래 ID와 품목 원장을 유지하고 신규 주문에 고객 요청과 예약 확인을 연결한다.
ALTER TABLE orders
    ADD COLUMN client_order_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN warehouse_code VARCHAR(64) NULL,
    ADD COLUMN reservation_expires_at DATETIME(6) NULL,
    ADD COLUMN reservation_error VARCHAR(40) NULL,
    ADD COLUMN reservation_owner CHAR(36) CHARACTER SET ascii NULL,
    ADD COLUMN reservation_lease_until DATETIME(6) NULL,
    ADD UNIQUE KEY uk_orders_member_client (member_id, client_order_id);

CREATE TABLE shop_order_creation_key (
    member_id BIGINT NOT NULL,
    request_key VARBINARY(256) NOT NULL,
    order_id BIGINT NOT NULL,
    PRIMARY KEY (member_id, request_key),
    CONSTRAINT fk_shop_order_creation_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_shop_order_creation_order FOREIGN KEY (order_id) REFERENCES orders (id)
) ENGINE=InnoDB;