ALTER TABLE sales ADD COLUMN erp_reservation_confirmed_at DATETIME(6) NULL;

CREATE TABLE sale_creation_key (
  store_id BIGINT NOT NULL,
  request_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  sale_id BIGINT NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  erp_location_code VARCHAR(64) NOT NULL,
  PRIMARY KEY (store_id, request_key),
  KEY ix_sale_creation_key_sale (sale_id),
  CONSTRAINT fk_sale_creation_key_store FOREIGN KEY (store_id) REFERENCES store (id),
  CONSTRAINT fk_sale_creation_key_sale FOREIGN KEY (sale_id) REFERENCES sales (id)
) ENGINE=InnoDB;
