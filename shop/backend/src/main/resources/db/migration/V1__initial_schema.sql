CREATE TABLE `member` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `email` VARCHAR(254) NOT NULL,
  `password_hash` VARCHAR(255) NOT NULL,
  `display_name` VARCHAR(160) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  `created_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_member_1 (`email`)
) ENGINE=InnoDB;

CREATE TABLE `cart` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `member_id` BIGINT NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_cart_1 (`member_id`),
  CONSTRAINT fk_cart_1 FOREIGN KEY (`member_id`) REFERENCES `member` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `cart_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `cart_id` BIGINT NOT NULL,
  `sku_code` VARCHAR(64) NOT NULL,
  `quantity` INT UNSIGNED NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_cart_item_1 (`cart_id`, `sku_code`),
  CONSTRAINT fk_cart_item_1 FOREIGN KEY (`cart_id`) REFERENCES `cart` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `orders` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `member_id` BIGINT NOT NULL,
  `external_transaction_id` VARCHAR(64) NOT NULL,
  `erp_reservation_id` VARCHAR(64) NULL,
  `status` VARCHAR(32) NOT NULL,
  `integration_status` VARCHAR(32) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `paid_at` DATETIME(6) NULL,
  `shipped_at` DATETIME(6) NULL,
  `cancelled_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_orders_1 (`external_transaction_id`),
  KEY ix_orders_1 (`member_id`, `created_at`),
  CONSTRAINT fk_orders_1 FOREIGN KEY (`member_id`) REFERENCES `member` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `order_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_id` BIGINT NOT NULL,
  `external_item_id` VARCHAR(64) NOT NULL,
  `sku_code` VARCHAR(64) NOT NULL,
  `product_name` VARCHAR(160) NOT NULL,
  `quantity` INT UNSIGNED NOT NULL,
  `unit_price` DECIMAL(15,0) NOT NULL,
  `discount_amount` DECIMAL(15,0) NOT NULL,
  `paid_amount` DECIMAL(15,0) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_order_item_1 (`order_id`, `external_item_id`),
  CONSTRAINT fk_order_item_1 FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `payment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_id` BIGINT NOT NULL,
  `payment_reference` VARCHAR(64) NOT NULL,
  `amount` DECIMAL(15,0) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `completed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_payment_1 (`payment_reference`),
  CONSTRAINT fk_payment_1 FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`),
  CHECK (amount >= 0)
) ENGINE=InnoDB;

CREATE TABLE `order_return` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_id` BIGINT NOT NULL,
  `return_reference` VARCHAR(64) NOT NULL,
  `erp_return_reference` VARCHAR(64) NULL,
  `status` VARCHAR(32) NOT NULL,
  `requested_at` DATETIME(6) NOT NULL,
  `inspected_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_order_return_1 (`return_reference`),
  UNIQUE KEY uk_order_return_2 (`erp_return_reference`),
  CONSTRAINT fk_order_return_1 FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `order_return_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_return_id` BIGINT NOT NULL,
  `order_item_id` BIGINT NOT NULL,
  `requested_quantity` INT UNSIGNED NOT NULL,
  `normal_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `defective_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_order_return_item_1 (`order_return_id`, `order_item_id`),
  CONSTRAINT fk_order_return_item_1 FOREIGN KEY (`order_return_id`) REFERENCES `order_return` (`id`),
  CONSTRAINT fk_order_return_item_2 FOREIGN KEY (`order_item_id`) REFERENCES `order_item` (`id`),
  CHECK (requested_quantity > 0),
  CHECK (normal_quantity + defective_quantity <= requested_quantity)
) ENGINE=InnoDB;

CREATE TABLE `refund` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `payment_id` BIGINT NOT NULL,
  `order_return_id` BIGINT NULL,
  `refund_reference` VARCHAR(64) NOT NULL,
  `full_refund_payment_id` BIGINT NULL,
  `purpose` VARCHAR(32) NOT NULL,
  `amount` DECIMAL(15,0) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `completed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_refund_1 (`refund_reference`),
  UNIQUE KEY uk_refund_2 (`full_refund_payment_id`),
  CONSTRAINT fk_refund_1 FOREIGN KEY (`payment_id`) REFERENCES `payment` (`id`),
  CONSTRAINT fk_refund_2 FOREIGN KEY (`order_return_id`) REFERENCES `order_return` (`id`),
  CHECK (amount >= 0),
  CHECK (full_refund_payment_id IS NULL OR (full_refund_payment_id = payment_id AND order_return_id IS NULL))
) ENGINE=InnoDB;

CREATE TABLE `refund_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `refund_id` BIGINT NOT NULL,
  `order_return_item_id` BIGINT NOT NULL,
  `amount` DECIMAL(15,0) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_refund_item_1 (`refund_id`, `order_return_item_id`),
  CONSTRAINT fk_refund_item_1 FOREIGN KEY (`refund_id`) REFERENCES `refund` (`id`),
  CONSTRAINT fk_refund_item_2 FOREIGN KEY (`order_return_item_id`) REFERENCES `order_return_item` (`id`),
  CHECK (amount >= 0)
) ENGINE=InnoDB;

CREATE TABLE `integration_outbox` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `event_id` VARCHAR(64) NOT NULL,
  `external_transaction_id` VARCHAR(64) NOT NULL,
  `event_type` VARCHAR(32) NOT NULL,
  `payload` JSON NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `attempt_count` INT UNSIGNED NOT NULL DEFAULT 0,
  `created_at` DATETIME(6) NOT NULL,
  `next_attempt_at` DATETIME(6) NULL,
  `last_error_code` VARCHAR(64) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_integration_outbox_1 (`event_id`),
  KEY ix_integration_outbox_1 (`status`, `next_attempt_at`)
) ENGINE=InnoDB;
