CREATE TABLE `store` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  `erp_location_code` VARCHAR(64) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_store_1 (`code`),
  UNIQUE KEY uk_store_2 (`erp_location_code`)
) ENGINE=InnoDB;

CREATE TABLE `terminal` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `store_id` BIGINT NOT NULL,
  `code` VARCHAR(64) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_terminal_1 (`store_id`, `code`),
  CONSTRAINT fk_terminal_1 FOREIGN KEY (`store_id`) REFERENCES `store` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `employee` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `erp_employee_code` VARCHAR(64) NOT NULL,
  `store_id` BIGINT NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_employee_1 (`erp_employee_code`),
  CONSTRAINT fk_employee_1 FOREIGN KEY (`store_id`) REFERENCES `store` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `user_account` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `employee_id` BIGINT NOT NULL,
  `login_id` VARCHAR(160) NOT NULL,
  `password_hash` VARCHAR(255) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_user_account_1 (`employee_id`),
  UNIQUE KEY uk_user_account_2 (`login_id`),
  CONSTRAINT fk_user_account_1 FOREIGN KEY (`employee_id`) REFERENCES `employee` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `sales` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `store_id` BIGINT NOT NULL,
  `employee_id` BIGINT NOT NULL,
  `terminal_id` BIGINT NOT NULL,
  `external_transaction_id` VARCHAR(64) NOT NULL,
  `erp_reservation_id` VARCHAR(64) NULL,
  `status` VARCHAR(32) NOT NULL,
  `integration_status` VARCHAR(32) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `completed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_1 (`external_transaction_id`),
  KEY ix_sales_1 (`store_id`, `completed_at`),
  CONSTRAINT fk_sales_1 FOREIGN KEY (`store_id`) REFERENCES `store` (`id`),
  CONSTRAINT fk_sales_2 FOREIGN KEY (`employee_id`) REFERENCES `employee` (`id`),
  CONSTRAINT fk_sales_3 FOREIGN KEY (`terminal_id`) REFERENCES `terminal` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `sales_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_id` BIGINT NOT NULL,
  `external_item_id` VARCHAR(64) NOT NULL,
  `sku_code` VARCHAR(64) NOT NULL,
  `product_name` VARCHAR(160) NOT NULL,
  `quantity` INT UNSIGNED NOT NULL,
  `unit_price` DECIMAL(15,0) NOT NULL,
  `discount_amount` DECIMAL(15,0) NOT NULL,
  `paid_amount` DECIMAL(15,0) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_item_1 (`sales_id`, `external_item_id`),
  CONSTRAINT fk_sales_item_1 FOREIGN KEY (`sales_id`) REFERENCES `sales` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `payment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_id` BIGINT NOT NULL,
  `payment_reference` VARCHAR(64) NOT NULL,
  `amount` DECIMAL(15,0) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `completed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_payment_1 (`payment_reference`),
  CONSTRAINT fk_payment_1 FOREIGN KEY (`sales_id`) REFERENCES `sales` (`id`),
  CHECK (amount >= 0)
) ENGINE=InnoDB;

CREATE TABLE `sales_return` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_id` BIGINT NOT NULL,
  `return_reference` VARCHAR(64) NOT NULL,
  `erp_return_reference` VARCHAR(64) NULL,
  `status` VARCHAR(32) NOT NULL,
  `requested_at` DATETIME(6) NOT NULL,
  `inspected_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_return_1 (`return_reference`),
  UNIQUE KEY uk_sales_return_2 (`erp_return_reference`),
  CONSTRAINT fk_sales_return_1 FOREIGN KEY (`sales_id`) REFERENCES `sales` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `sales_return_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_return_id` BIGINT NOT NULL,
  `sales_item_id` BIGINT NOT NULL,
  `requested_quantity` INT UNSIGNED NOT NULL,
  `normal_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `defective_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_return_item_1 (`sales_return_id`, `sales_item_id`),
  CONSTRAINT fk_sales_return_item_1 FOREIGN KEY (`sales_return_id`) REFERENCES `sales_return` (`id`),
  CONSTRAINT fk_sales_return_item_2 FOREIGN KEY (`sales_item_id`) REFERENCES `sales_item` (`id`),
  CHECK (requested_quantity > 0),
  CHECK (normal_quantity + defective_quantity <= requested_quantity)
) ENGINE=InnoDB;

CREATE TABLE `refund` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `payment_id` BIGINT NOT NULL,
  `sales_return_id` BIGINT NULL,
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
  CONSTRAINT fk_refund_2 FOREIGN KEY (`sales_return_id`) REFERENCES `sales_return` (`id`),
  CHECK (amount >= 0),
  CHECK (full_refund_payment_id IS NULL OR (full_refund_payment_id = payment_id AND sales_return_id IS NULL))
) ENGINE=InnoDB;

CREATE TABLE `refund_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `refund_id` BIGINT NOT NULL,
  `sales_return_item_id` BIGINT NOT NULL,
  `amount` DECIMAL(15,0) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_refund_item_1 (`refund_id`, `sales_return_item_id`),
  CONSTRAINT fk_refund_item_1 FOREIGN KEY (`refund_id`) REFERENCES `refund` (`id`),
  CONSTRAINT fk_refund_item_2 FOREIGN KEY (`sales_return_item_id`) REFERENCES `sales_return_item` (`id`),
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
