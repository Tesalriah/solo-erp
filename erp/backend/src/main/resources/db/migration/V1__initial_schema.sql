CREATE TABLE `category` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_category_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `season` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_season_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `supplier` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_supplier_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `location` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  `type` VARCHAR(32) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_location_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `department` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_department_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `role` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_role_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `permission` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_permission_1 (`code`)
) ENGINE=InnoDB;

CREATE TABLE `employee` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `code` VARCHAR(64) NOT NULL,
  `name` VARCHAR(160) NOT NULL,
  `employment_status` VARCHAR(32) NOT NULL,
  `department_id` BIGINT NULL,
  `location_id` BIGINT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_employee_1 (`code`),
  CONSTRAINT fk_employee_1 FOREIGN KEY (`department_id`) REFERENCES `department` (`id`),
  CONSTRAINT fk_employee_2 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`)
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

CREATE TABLE `employee_role` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `employee_id` BIGINT NOT NULL,
  `role_id` BIGINT NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_employee_role_1 (`employee_id`, `role_id`),
  CONSTRAINT fk_employee_role_1 FOREIGN KEY (`employee_id`) REFERENCES `employee` (`id`),
  CONSTRAINT fk_employee_role_2 FOREIGN KEY (`role_id`) REFERENCES `role` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `role_permission` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `role_id` BIGINT NOT NULL,
  `permission_id` BIGINT NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_role_permission_1 (`role_id`, `permission_id`),
  CONSTRAINT fk_role_permission_1 FOREIGN KEY (`role_id`) REFERENCES `role` (`id`),
  CONSTRAINT fk_role_permission_2 FOREIGN KEY (`permission_id`) REFERENCES `permission` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `product` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(160) NOT NULL,
  `category_id` BIGINT NOT NULL,
  `season_id` BIGINT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  CONSTRAINT fk_product_1 FOREIGN KEY (`category_id`) REFERENCES `category` (`id`),
  CONSTRAINT fk_product_2 FOREIGN KEY (`season_id`) REFERENCES `season` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `product_variant` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `sku_code` VARCHAR(64) NOT NULL,
  `color` VARCHAR(64) NOT NULL,
  `size` VARCHAR(64) NOT NULL,
  `barcode` VARCHAR(64) NULL,
  `purchase_cost` DECIMAL(15,0) NOT NULL,
  `base_price` DECIMAL(15,0) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_product_variant_1 (`sku_code`),
  UNIQUE KEY uk_product_variant_2 (`barcode`),
  CONSTRAINT fk_product_variant_1 FOREIGN KEY (`product_id`) REFERENCES `product` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `inventory` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_variant_id` BIGINT NOT NULL,
  `location_id` BIGINT NOT NULL,
  `on_hand_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `reserved_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `defective_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `safety_stock_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `reservation_on_hold` TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_inventory_1 (`product_variant_id`, `location_id`),
  CONSTRAINT fk_inventory_1 FOREIGN KEY (`product_variant_id`) REFERENCES `product_variant` (`id`),
  CONSTRAINT fk_inventory_2 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`),
  CHECK (on_hand_quantity >= reserved_quantity)
) ENGINE=InnoDB;

CREATE TABLE `inventory_reservation` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `reservation_code` VARCHAR(64) NOT NULL,
  `source_system` VARCHAR(32) NOT NULL,
  `external_transaction_id` VARCHAR(64) NOT NULL,
  `location_id` BIGINT NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `expires_at` DATETIME(6) NULL,
  `confirmed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_inventory_reservation_1 (`reservation_code`),
  KEY ix_inventory_reservation_1 (`status`, `expires_at`),
  KEY ix_inventory_reservation_2 (`source_system`, `external_transaction_id`),
  CONSTRAINT fk_inventory_reservation_1 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `inventory_reservation_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `reservation_id` BIGINT NOT NULL,
  `inventory_id` BIGINT NOT NULL,
  `quantity` INT UNSIGNED NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_inventory_reservation_item_1 (`reservation_id`, `inventory_id`),
  CONSTRAINT fk_inventory_reservation_item_1 FOREIGN KEY (`reservation_id`) REFERENCES `inventory_reservation` (`id`),
  CONSTRAINT fk_inventory_reservation_item_2 FOREIGN KEY (`inventory_id`) REFERENCES `inventory` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `inventory_history` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `inventory_id` BIGINT NOT NULL,
  `event_type` VARCHAR(32) NOT NULL,
  `reference_id` VARCHAR(64) NOT NULL,
  `actor_employee_id` BIGINT NULL,
  `occurred_at` DATETIME(6) NOT NULL,
  `on_hand_before` INT UNSIGNED NOT NULL,
  `on_hand_after` INT UNSIGNED NOT NULL,
  `reserved_before` INT UNSIGNED NOT NULL,
  `reserved_after` INT UNSIGNED NOT NULL,
  `defective_before` INT UNSIGNED NOT NULL,
  `defective_after` INT UNSIGNED NOT NULL,
  PRIMARY KEY (`id`),
  KEY ix_inventory_history_1 (`inventory_id`, `occurred_at`),
  KEY ix_inventory_history_2 (`reference_id`),
  CONSTRAINT fk_inventory_history_1 FOREIGN KEY (`inventory_id`) REFERENCES `inventory` (`id`),
  CONSTRAINT fk_inventory_history_2 FOREIGN KEY (`actor_employee_id`) REFERENCES `employee` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `stock_count` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `location_id` BIGINT NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `recorded_at` DATETIME(6) NOT NULL,
  `requested_by_employee_id` BIGINT NOT NULL,
  `approved_by_employee_id` BIGINT NULL,
  `approved_at` DATETIME(6) NULL,
  `decision_reason` VARCHAR(512) NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT fk_stock_count_1 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`),
  CONSTRAINT fk_stock_count_2 FOREIGN KEY (`requested_by_employee_id`) REFERENCES `employee` (`id`),
  CONSTRAINT fk_stock_count_3 FOREIGN KEY (`approved_by_employee_id`) REFERENCES `employee` (`id`),
  CHECK (approved_by_employee_id IS NULL OR requested_by_employee_id <> approved_by_employee_id)
) ENGINE=InnoDB;

CREATE TABLE `stock_count_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `stock_count_id` BIGINT NOT NULL,
  `inventory_id` BIGINT NOT NULL,
  `counted_quantity` INT UNSIGNED NOT NULL,
  `book_quantity` INT UNSIGNED NOT NULL,
  `reserved_at_count` INT UNSIGNED NOT NULL,
  `adjustment_quantity` INT NULL,
  `hold_reason` VARCHAR(512) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_stock_count_item_1 (`stock_count_id`, `inventory_id`),
  CONSTRAINT fk_stock_count_item_1 FOREIGN KEY (`stock_count_id`) REFERENCES `stock_count` (`id`),
  CONSTRAINT fk_stock_count_item_2 FOREIGN KEY (`inventory_id`) REFERENCES `inventory` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `purchase_order` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_number` VARCHAR(64) NOT NULL,
  `supplier_id` BIGINT NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `requested_at` DATETIME(6) NOT NULL,
  `requested_by_employee_id` BIGINT NOT NULL,
  `approved_by_employee_id` BIGINT NULL,
  `approved_at` DATETIME(6) NULL,
  `decision_reason` VARCHAR(512) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_purchase_order_1 (`order_number`),
  CONSTRAINT fk_purchase_order_1 FOREIGN KEY (`supplier_id`) REFERENCES `supplier` (`id`),
  CONSTRAINT fk_purchase_order_2 FOREIGN KEY (`requested_by_employee_id`) REFERENCES `employee` (`id`),
  CONSTRAINT fk_purchase_order_3 FOREIGN KEY (`approved_by_employee_id`) REFERENCES `employee` (`id`),
  CHECK (approved_by_employee_id IS NULL OR requested_by_employee_id <> approved_by_employee_id)
) ENGINE=InnoDB;

CREATE TABLE `purchase_order_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `purchase_order_id` BIGINT NOT NULL,
  `product_variant_id` BIGINT NOT NULL,
  `ordered_quantity` INT UNSIGNED NOT NULL,
  `received_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `cancelled_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `unit_cost` DECIMAL(15,0) NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT fk_purchase_order_item_1 FOREIGN KEY (`purchase_order_id`) REFERENCES `purchase_order` (`id`),
  CONSTRAINT fk_purchase_order_item_2 FOREIGN KEY (`product_variant_id`) REFERENCES `product_variant` (`id`),
  CHECK (ordered_quantity > 0),
  CHECK (received_quantity + cancelled_quantity <= ordered_quantity)
) ENGINE=InnoDB;

CREATE TABLE `inbound` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `receipt_number` VARCHAR(64) NOT NULL,
  `purchase_order_id` BIGINT NOT NULL,
  `location_id` BIGINT NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `confirmed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_inbound_1 (`receipt_number`),
  CONSTRAINT fk_inbound_1 FOREIGN KEY (`purchase_order_id`) REFERENCES `purchase_order` (`id`),
  CONSTRAINT fk_inbound_2 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `inbound_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `inbound_id` BIGINT NOT NULL,
  `purchase_order_item_id` BIGINT NOT NULL,
  `quantity` INT UNSIGNED NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_inbound_item_1 (`inbound_id`, `purchase_order_item_id`),
  CONSTRAINT fk_inbound_item_1 FOREIGN KEY (`inbound_id`) REFERENCES `inbound` (`id`),
  CONSTRAINT fk_inbound_item_2 FOREIGN KEY (`purchase_order_item_id`) REFERENCES `purchase_order_item` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `outbound` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `reservation_id` BIGINT NOT NULL,
  `location_id` BIGINT NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `confirmed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_outbound_1 (`reservation_id`),
  CONSTRAINT fk_outbound_1 FOREIGN KEY (`reservation_id`) REFERENCES `inventory_reservation` (`id`),
  CONSTRAINT fk_outbound_2 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `outbound_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `outbound_id` BIGINT NOT NULL,
  `reservation_item_id` BIGINT NOT NULL,
  `quantity` INT UNSIGNED NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_outbound_item_1 (`outbound_id`, `reservation_item_id`),
  CONSTRAINT fk_outbound_item_1 FOREIGN KEY (`outbound_id`) REFERENCES `outbound` (`id`),
  CONSTRAINT fk_outbound_item_2 FOREIGN KEY (`reservation_item_id`) REFERENCES `inventory_reservation_item` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `stock_transfer` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `transfer_number` VARCHAR(64) NOT NULL,
  `source_location_id` BIGINT NOT NULL,
  `destination_location_id` BIGINT NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `requested_at` DATETIME(6) NOT NULL,
  `requested_by_employee_id` BIGINT NOT NULL,
  `approved_by_employee_id` BIGINT NULL,
  `approved_at` DATETIME(6) NULL,
  `decision_reason` VARCHAR(512) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_stock_transfer_1 (`transfer_number`),
  CONSTRAINT fk_stock_transfer_1 FOREIGN KEY (`source_location_id`) REFERENCES `location` (`id`),
  CONSTRAINT fk_stock_transfer_2 FOREIGN KEY (`destination_location_id`) REFERENCES `location` (`id`),
  CONSTRAINT fk_stock_transfer_3 FOREIGN KEY (`requested_by_employee_id`) REFERENCES `employee` (`id`),
  CONSTRAINT fk_stock_transfer_4 FOREIGN KEY (`approved_by_employee_id`) REFERENCES `employee` (`id`),
  CHECK (source_location_id <> destination_location_id),
  CHECK (approved_by_employee_id IS NULL OR requested_by_employee_id <> approved_by_employee_id)
) ENGINE=InnoDB;

CREATE TABLE `stock_transfer_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `stock_transfer_id` BIGINT NOT NULL,
  `product_variant_id` BIGINT NOT NULL,
  `requested_quantity` INT UNSIGNED NOT NULL,
  `shipped_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `received_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  `approved_loss_quantity` INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_stock_transfer_item_1 (`stock_transfer_id`, `product_variant_id`),
  CONSTRAINT fk_stock_transfer_item_1 FOREIGN KEY (`stock_transfer_id`) REFERENCES `stock_transfer` (`id`),
  CONSTRAINT fk_stock_transfer_item_2 FOREIGN KEY (`product_variant_id`) REFERENCES `product_variant` (`id`),
  CHECK (requested_quantity > 0),
  CHECK (shipped_quantity <= requested_quantity),
  CHECK (received_quantity + approved_loss_quantity <= shipped_quantity)
) ENGINE=InnoDB;

CREATE TABLE `stock_transfer_event` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `transfer_item_id` BIGINT NOT NULL,
  `event_type` VARCHAR(32) NOT NULL,
  `observed_quantity` INT UNSIGNED NOT NULL,
  `confirmed_quantity` INT UNSIGNED NOT NULL,
  `actor_employee_id` BIGINT NOT NULL,
  `approved_by_employee_id` BIGINT NULL,
  `reason` VARCHAR(512) NULL,
  `occurred_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT fk_stock_transfer_event_1 FOREIGN KEY (`transfer_item_id`) REFERENCES `stock_transfer_item` (`id`),
  CONSTRAINT fk_stock_transfer_event_2 FOREIGN KEY (`actor_employee_id`) REFERENCES `employee` (`id`),
  CONSTRAINT fk_stock_transfer_event_3 FOREIGN KEY (`approved_by_employee_id`) REFERENCES `employee` (`id`),
  CHECK (approved_by_employee_id IS NULL OR actor_employee_id <> approved_by_employee_id)
) ENGINE=InnoDB;

CREATE TABLE `sales` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `source_system` VARCHAR(32) NOT NULL,
  `external_transaction_id` VARCHAR(64) NOT NULL,
  `location_id` BIGINT NOT NULL,
  `reservation_id` BIGINT NOT NULL,
  `recognized_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_1 (`source_system`, `external_transaction_id`),
  KEY ix_sales_1 (`recognized_at`, `source_system`),
  CONSTRAINT fk_sales_1 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`),
  CONSTRAINT fk_sales_2 FOREIGN KEY (`reservation_id`) REFERENCES `inventory_reservation` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `sales_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_id` BIGINT NOT NULL,
  `product_variant_id` BIGINT NOT NULL,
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
  CONSTRAINT fk_sales_item_2 FOREIGN KEY (`product_variant_id`) REFERENCES `product_variant` (`id`),
  CHECK (quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE `sales_return` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_id` BIGINT NOT NULL,
  `location_id` BIGINT NOT NULL,
  `source_system` VARCHAR(32) NOT NULL,
  `external_return_id` VARCHAR(64) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `requested_at` DATETIME(6) NOT NULL,
  `inspected_at` DATETIME(6) NULL,
  `inspected_by_employee_id` BIGINT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_return_1 (`source_system`, `external_return_id`),
  CONSTRAINT fk_sales_return_1 FOREIGN KEY (`sales_id`) REFERENCES `sales` (`id`),
  CONSTRAINT fk_sales_return_2 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`),
  CONSTRAINT fk_sales_return_3 FOREIGN KEY (`inspected_by_employee_id`) REFERENCES `employee` (`id`)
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

CREATE TABLE `sales_return_refund` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `sales_return_id` BIGINT NOT NULL,
  `source_system` VARCHAR(32) NOT NULL,
  `external_refund_id` VARCHAR(64) NOT NULL,
  `completed_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_return_refund_1 (`source_system`, `external_refund_id`),
  KEY ix_sales_return_refund_1 (`completed_at`),
  CONSTRAINT fk_sales_return_refund_1 FOREIGN KEY (`sales_return_id`) REFERENCES `sales_return` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `sales_return_refund_item` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `refund_id` BIGINT NOT NULL,
  `sales_return_item_id` BIGINT NOT NULL,
  `amount` DECIMAL(15,0) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_sales_return_refund_item_1 (`refund_id`, `sales_return_item_id`),
  CONSTRAINT fk_sales_return_refund_item_1 FOREIGN KEY (`refund_id`) REFERENCES `sales_return_refund` (`id`),
  CONSTRAINT fk_sales_return_refund_item_2 FOREIGN KEY (`sales_return_item_id`) REFERENCES `sales_return_item` (`id`),
  CHECK (amount >= 0)
) ENGINE=InnoDB;

CREATE TABLE `integration_client` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `client_id` VARCHAR(64) NOT NULL,
  `secret_hash` VARCHAR(255) NOT NULL,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_integration_client_1 (`client_id`)
) ENGINE=InnoDB;

CREATE TABLE `integration_client_scope` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `integration_client_id` BIGINT NOT NULL,
  `scope` VARCHAR(64) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_integration_client_scope_1 (`integration_client_id`, `scope`),
  CONSTRAINT fk_integration_client_scope_1 FOREIGN KEY (`integration_client_id`) REFERENCES `integration_client` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `integration_client_location` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `integration_client_id` BIGINT NOT NULL,
  `location_id` BIGINT NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_integration_client_location_1 (`integration_client_id`, `location_id`),
  CONSTRAINT fk_integration_client_location_1 FOREIGN KEY (`integration_client_id`) REFERENCES `integration_client` (`id`),
  CONSTRAINT fk_integration_client_location_2 FOREIGN KEY (`location_id`) REFERENCES `location` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `integration_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `integration_client_id` BIGINT NULL,
  `operation` VARCHAR(64) NOT NULL,
  `transaction_id` VARCHAR(64) NULL,
  `request_id` VARCHAR(64) NULL,
  `trace_id` VARCHAR(64) NOT NULL,
  `result` VARCHAR(32) NOT NULL,
  `reason` VARCHAR(512) NULL,
  `occurred_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY ix_integration_log_1 (`trace_id`),
  KEY ix_integration_log_2 (`transaction_id`),
  KEY ix_integration_log_3 (`occurred_at`),
  CONSTRAINT fk_integration_log_1 FOREIGN KEY (`integration_client_id`) REFERENCES `integration_client` (`id`)
) ENGINE=InnoDB;

CREATE TABLE `audit_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `actor_type` VARCHAR(32) NOT NULL,
  `actor_identifier` VARCHAR(64) NOT NULL,
  `operation` VARCHAR(64) NOT NULL,
  `target_type` VARCHAR(32) NOT NULL,
  `target_identifier` VARCHAR(64) NOT NULL,
  `trace_id` VARCHAR(64) NOT NULL,
  `result` VARCHAR(32) NOT NULL,
  `reason` VARCHAR(512) NULL,
  `occurred_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY ix_audit_log_1 (`occurred_at`),
  KEY ix_audit_log_2 (`trace_id`)
) ENGINE=InnoDB;

CREATE TABLE `idempotency_record` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `source_system` VARCHAR(32) NOT NULL,
  `operation` VARCHAR(64) NOT NULL,
  `idempotency_key` VARCHAR(64) NOT NULL,
  `request_hash` CHAR(64) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `result_code` SMALLINT NULL,
  `result_body` JSON NULL,
  `created_at` DATETIME(6) NOT NULL,
  `completed_at` DATETIME(6) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY uk_idempotency_record_1 (`source_system`, `operation`, `idempotency_key`),
  KEY ix_idempotency_record_1 (`completed_at`)
) ENGINE=InnoDB;
