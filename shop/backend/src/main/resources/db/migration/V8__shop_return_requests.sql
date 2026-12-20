ALTER TABLE order_return
    ADD COLUMN client_return_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN warehouse_code VARCHAR(64) NULL,
    ADD COLUMN submission_failure VARCHAR(64) NULL,
    ADD COLUMN refunded_amount DECIMAL(15,0) NOT NULL DEFAULT 0,
    ADD UNIQUE KEY uk_shop_return_order_client (order_id, client_return_id);

CREATE TABLE shop_return_request_key (
    member_id BIGINT NOT NULL,
    request_key VARBINARY(256) NOT NULL,
    order_return_id BIGINT NOT NULL,
    PRIMARY KEY (member_id, request_key),
    CONSTRAINT fk_shop_return_request_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_shop_return_request_return FOREIGN KEY (order_return_id) REFERENCES order_return (id)
) ENGINE=InnoDB;
