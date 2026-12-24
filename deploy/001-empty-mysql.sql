-- MySQL baseline for a NEW, EMPTY database only. No shop data. Run with stop-on-error.
SET NAMES utf8mb4;

CREATE TABLE `audit_logs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `action` enum('METAL_RATE_CREATED','METAL_RATE_DELETED','ORDER_CREATED','ORDER_PAYMENT_STATUS_CHANGED','ORDER_STATUS_CHANGED','SALES_STAFF_ACTIVATED','SALES_STAFF_CREATED','SALES_STAFF_DEACTIVATED','SALES_STAFF_UPDATED') NOT NULL,
  `actor_email` varchar(150) DEFAULT NULL,
  `actor_user_id` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `details` varchar(500) DEFAULT NULL,
  `target_id` bigint DEFAULT NULL,
  `target_type` varchar(100) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_audit_actor` (`actor_user_id`),
  KEY `idx_audit_action` (`action`),
  KEY `idx_audit_created_at` (`created_at`),
  KEY `idx_audit_target` (`target_type`,`target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `cancelled_order` (
  `order_id` varchar(64) NOT NULL,
  `cancelled_at` datetime(6) NOT NULL,
  PRIMARY KEY (`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `customers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `address` varchar(255) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `email` varchar(150) NOT NULL,
  `name` varchar(100) NOT NULL,
  `phone` varchar(10) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_customers_phone` (`phone`),
  UNIQUE KEY `uk_customers_email` (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `gateway_payment_attempts` (
  `id` varchar(255) NOT NULL,
  `account_id` bigint DEFAULT NULL,
  `amount` decimal(14,2) NOT NULL,
  `checkout_url` varchar(1000) DEFAULT NULL,
  `created_by` varchar(150) NOT NULL,
  `expires_at` datetime(6) DEFAULT NULL,
  `gateway_mode` varchar(8) DEFAULT NULL,
  `gateway_order_id` varchar(64) DEFAULT NULL,
  `last_sequence` bigint NOT NULL,
  `next_poll` datetime(6) DEFAULT NULL,
  `order_id` bigint NOT NULL,
  `payment_id` bigint NOT NULL,
  `state` varchar(30) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK49xux687bgudel2v6afdv05te` (`payment_id`),
  UNIQUE KEY `UK2oh90t2d0s1iim1t6ym5a3vgm` (`gateway_order_id`),
  KEY `idx_gateway_poll` (`state`,`next_poll`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `gateway_webhook_events` (
  `id` varchar(64) NOT NULL,
  `attempt_id` varchar(36) NOT NULL,
  `attempts` int NOT NULL,
  `last_error` varchar(100) DEFAULT NULL,
  `next_try` datetime(6) DEFAULT NULL,
  `payload` longtext NOT NULL,
  `processed` bit(1) NOT NULL,
  `received_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_gateway_retry` (`processed`,`next_try`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `inventory` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `available_quantity` int NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `product_id` bigint NOT NULL,
  `reorder_level` int NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_inventory_product` (`product_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `invoices` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active_order_id` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `customer_address` varchar(1000) DEFAULT NULL,
  `customer_email` varchar(255) DEFAULT NULL,
  `customer_id` bigint NOT NULL,
  `customer_name` varchar(255) DEFAULT NULL,
  `customer_phone` varchar(50) DEFAULT NULL,
  `discount_amount` decimal(14,2) NOT NULL,
  `grand_total` decimal(14,2) NOT NULL,
  `invoice_number` varchar(40) DEFAULT NULL,
  `order_id` bigint DEFAULT NULL,
  `status` enum('CANCELLED','GENERATED','PAID') NOT NULL,
  `subtotal` decimal(14,2) NOT NULL,
  `tax_amount` decimal(14,2) NOT NULL,
  `taxable_amount` decimal(14,2) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK3gp3bn542tswnovobd86vaose` (`active_order_id`),
  UNIQUE KEY `UKl1x55mfsay7co0r3m9ynvipd5` (`invoice_number`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `metal_rates` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `created_by` varchar(100) NOT NULL,
  `currency` varchar(3) NOT NULL,
  `effective_from` datetime(6) NOT NULL,
  `metal_type` enum('GOLD','PLATINUM','SILVER') NOT NULL,
  `purity` enum('K18','K22','K24','PLATINUM_950','SILVER_925') NOT NULL,
  `rate_per_gram` decimal(12,2) NOT NULL,
  `remarks` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_metal_rate_metal_purity_effective` (`metal_type`,`purity`,`effective_from`),
  KEY `idx_metal_rate_lookup` (`metal_type`,`purity`,`effective_from`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `orders` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `created_by` varchar(100) NOT NULL,
  `customer_id` bigint NOT NULL,
  `discount_amount` decimal(14,2) NOT NULL,
  `order_number` varchar(30) NOT NULL,
  `order_status` enum('CANCELLED','COMPLETED','CONFIRMED','DELIVERED','IN_PROGRESS','PENDING','READY_FOR_BILLING','REJECTED') NOT NULL,
  `payment_status` enum('PAID','PARTIALLY_PAID','REFUNDED','UNPAID') NOT NULL,
  `subtotal_amount` decimal(14,2) NOT NULL,
  `tax_amount` decimal(14,2) NOT NULL,
  `tax_rate_percent` decimal(5,2) NOT NULL,
  `total_amount` decimal(14,2) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `updated_by` varchar(100) DEFAULT NULL,
  `version` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKnthkiu7pgmnqnu86i2jyoe2v7` (`order_number`),
  KEY `idx_orders_customer_id` (`customer_id`),
  KEY `idx_orders_status_created` (`order_status`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `payments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(14,2) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by` varchar(150) DEFAULT NULL,
  `currency` varchar(3) NOT NULL,
  `external_reference` varchar(100) DEFAULT NULL,
  `gateway_managed` bit(1) NOT NULL,
  `gateway_mode` varchar(8) DEFAULT NULL,
  `invoice_id` bigint NOT NULL,
  `payment_date` datetime(6) DEFAULT NULL,
  `payment_method` enum('BANK_TRANSFER','CARD','CASH','UPI') NOT NULL,
  `personal_upi_reference` varchar(12) DEFAULT NULL,
  `personal_upi_token` varchar(36) DEFAULT NULL,
  `refund_reason` varchar(500) DEFAULT NULL,
  `refunded_amount` decimal(14,2) NOT NULL,
  `status` enum('CANCELLED','COMPLETED','FAILED','PARTIALLY_REFUNDED','PENDING','REFUNDED') NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `verified_at` datetime(6) DEFAULT NULL,
  `verified_by` varchar(150) DEFAULT NULL,
  `version` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKaats7sbr5njshymxp6u52vpa3` (`personal_upi_reference`),
  UNIQUE KEY `UKerf6h9lx1q45tvfcb88rtruaj` (`personal_upi_token`),
  KEY `idx_payments_invoice_id` (`invoice_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `processed_event` (
  `event_id` varchar(64) NOT NULL,
  `event_type` varchar(50) DEFAULT NULL,
  `processed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`event_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `products` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `category` varchar(80) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `gross_weight` decimal(12,3) NOT NULL,
  `making_charge_type` enum('FIXED','PERCENTAGE','PER_GRAM') NOT NULL,
  `making_charge_value` decimal(12,2) NOT NULL,
  `metal_type` enum('GOLD','PLATINUM','SILVER') NOT NULL,
  `name` varchar(150) NOT NULL,
  `net_weight` decimal(12,3) NOT NULL,
  `purity` enum('K18','K22','K24','PLATINUM_950','SILVER_925') NOT NULL,
  `sku` varchar(50) DEFAULT NULL,
  `stone_weight` decimal(12,3) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_products_sku` (`sku`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `revoked_tokens` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `expires_at` datetime(6) NOT NULL,
  `jti` varchar(36) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_revoked_tokens_jti` (`jti`),
  KEY `idx_revoked_tokens_expires_at` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `stock_movement` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `balance_after` int NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by` varchar(100) DEFAULT NULL,
  `movement_type` enum('ADJUSTMENT','RETURN','SALE','STOCK_IN') NOT NULL,
  `product_id` bigint NOT NULL,
  `quantity_change` int NOT NULL,
  `reason` varchar(255) DEFAULT NULL,
  `reference_id` varchar(64) DEFAULT NULL,
  `reference_type` varchar(30) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_movement_ref` (`product_id`,`movement_type`,`reference_type`,`reference_id`),
  KEY `idx_movement_product` (`product_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `users` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `email` varchar(150) NOT NULL,
  `name` varchar(100) NOT NULL,
  `password_hash` varchar(255) NOT NULL,
  `role` enum('ADMIN','SALES_STAFF') NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK6dotkott2kjsp8vw4d0m25fb7` (`email`),
  KEY `idx_users_active` (`active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `invoice_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `line_total` decimal(14,2) NOT NULL,
  `making_charge` decimal(14,2) NOT NULL,
  `metal_value` decimal(14,2) NOT NULL,
  `net_weight` decimal(12,3) NOT NULL,
  `product_id` bigint DEFAULT NULL,
  `quantity` int NOT NULL,
  `rate_per_gram` decimal(14,2) NOT NULL,
  `invoice_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `FK46ae0lhu1oqs7cv91fn6y9n7w` (`invoice_id`),
  CONSTRAINT `FK46ae0lhu1oqs7cv91fn6y9n7w` FOREIGN KEY (`invoice_id`) REFERENCES `invoices` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `order_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `line_total` decimal(14,2) NOT NULL,
  `making_charge` decimal(14,2) NOT NULL,
  `metal_rate_id` bigint NOT NULL,
  `metal_value` decimal(14,2) NOT NULL,
  `net_weight` decimal(12,3) NOT NULL,
  `product_id` bigint NOT NULL,
  `product_name` varchar(150) NOT NULL,
  `product_sku` varchar(50) DEFAULT NULL,
  `quantity` int NOT NULL,
  `rate_per_gram` decimal(12,2) NOT NULL,
  `order_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `FKbioxgbv59vetrxe0ejfubep1w` (`order_id`),
  CONSTRAINT `FKbioxgbv59vetrxe0ejfubep1w` FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
