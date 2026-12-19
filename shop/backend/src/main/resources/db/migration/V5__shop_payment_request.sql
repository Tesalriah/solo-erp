-- 기존 결제의 채널 거래 참조를 유지하고 신규 결제를 고객 요청 식별자로 대조한다.
ALTER TABLE payment
    ADD COLUMN client_payment_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uk_payment_order_client (order_id, client_payment_id);

CREATE TABLE shop_payment_request_key (
    member_id BIGINT NOT NULL,
    request_key VARBINARY(256) NOT NULL,
    payment_id BIGINT NOT NULL,
    PRIMARY KEY (member_id, request_key),
    CONSTRAINT fk_shop_payment_request_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_shop_payment_request_payment FOREIGN KEY (payment_id) REFERENCES payment (id)
) ENGINE=InnoDB;