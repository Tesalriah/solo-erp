CREATE TABLE shop_order_cancellation_request (
  member_id BIGINT NOT NULL,
  request_key VARBINARY(256) NOT NULL,
  order_id BIGINT NOT NULL,
  reason VARCHAR(512),
  requested_at DATETIME(6) NOT NULL,
  PRIMARY KEY (member_id, request_key),
  KEY ix_shop_order_cancellation (order_id),
  CONSTRAINT fk_shop_order_cancellation_member FOREIGN KEY (member_id) REFERENCES member (id),
  CONSTRAINT fk_shop_order_cancellation_order FOREIGN KEY (order_id) REFERENCES orders (id)
) ENGINE=InnoDB;

ALTER TABLE integration_outbox ADD COLUMN depends_on_event_id VARCHAR(64) NULL;
