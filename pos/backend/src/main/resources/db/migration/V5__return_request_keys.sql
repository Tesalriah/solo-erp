ALTER TABLE sales_return
    ADD COLUMN erp_location_code VARCHAR(64) NULL,
    ADD COLUMN submission_failure VARCHAR(64) NULL,
    ADD COLUMN refunded_amount DECIMAL(15,0) NOT NULL DEFAULT 0;

CREATE TABLE sale_return_request_key (
    store_id BIGINT NOT NULL,
    request_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    return_id BIGINT NOT NULL,
    PRIMARY KEY (store_id, request_key),
    CONSTRAINT fk_sale_return_request_key_store FOREIGN KEY (store_id) REFERENCES store (id),
    CONSTRAINT fk_sale_return_request_key_return FOREIGN KEY (return_id) REFERENCES sales_return (id)
) ENGINE=InnoDB;
