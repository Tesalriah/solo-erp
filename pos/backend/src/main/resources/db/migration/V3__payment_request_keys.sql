CREATE TABLE payment_request_key (
  store_id BIGINT NOT NULL,
  request_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  payment_id BIGINT NOT NULL,
  PRIMARY KEY (store_id, request_key),
  CONSTRAINT fk_payment_request_key_store FOREIGN KEY (store_id) REFERENCES store (id),
  CONSTRAINT fk_payment_request_key_payment FOREIGN KEY (payment_id) REFERENCES payment (id)
) ENGINE=InnoDB;
