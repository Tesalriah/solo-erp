CREATE TABLE sale_cancellation_request (
  store_id BIGINT NOT NULL,
  request_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  sale_id BIGINT NOT NULL,
  reason VARCHAR(512) NULL,
  requested_at DATETIME(6) NOT NULL,
  PRIMARY KEY (store_id, request_key),
  KEY ix_sale_cancellation_request_sale (sale_id),
  CONSTRAINT fk_sale_cancellation_request_store FOREIGN KEY (store_id) REFERENCES store (id),
  CONSTRAINT fk_sale_cancellation_request_sale FOREIGN KEY (sale_id) REFERENCES sales (id)
) ENGINE=InnoDB;
