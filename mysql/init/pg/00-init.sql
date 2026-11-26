-- pg MySQL 8.4 초기화 SQL: 데이터베이스, 테이블, 외래키 순서로 실행합니다.
-- 새 데이터 볼륨을 초기화할 때 한 번 실행합니다.

SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';

-- 00-create-databases.sql
CREATE DATABASE IF NOT EXISTS `pg_db`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 01-tables.sql
CREATE TABLE `pg_db`.`pg_merchant` (
  `merchant_key` BIGINT NOT NULL AUTO_INCREMENT,
  `pg_id` VARCHAR(64) NOT NULL,
  `pg_merchant_id` VARCHAR(64) NOT NULL,
  `platform_ref` VARCHAR(64) NOT NULL,
  `platform_code` VARCHAR(64) NOT NULL,
  `bank_fund_account_ref` VARCHAR(64) NOT NULL,
  PRIMARY KEY (`merchant_key`),
  UNIQUE KEY `uk_pg_merchant_01` (`pg_id`, `pg_merchant_id`),
  UNIQUE KEY `uk_pg_merchant_02` (`merchant_key`, `pg_id`)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `pg_db`.`pg_transaction` (
  `transaction_id` BIGINT NOT NULL AUTO_INCREMENT,
  `merchant_key` BIGINT NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `payment_id` VARCHAR(100) NOT NULL,
  `order_ref` VARCHAR(64) NOT NULL,
  `amount_krw` DECIMAL(19,0) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `approved_at` DATETIME(3) NOT NULL,
  `source_revision` INT UNSIGNED NOT NULL,
  `cancel_id` VARCHAR(64) NULL,
  `platform_cancel_request_id` VARCHAR(64) NULL,
  `cancel_requested_at` DATETIME(3) NULL,
  `customer_refund_status` VARCHAR(16) NOT NULL DEFAULT 'NONE',
  `bank_return_status` VARCHAR(16) NOT NULL DEFAULT 'NONE',
  `bank_refund_ref` VARCHAR(100) NULL,
  `last_bank_message_id` VARCHAR(100) NULL,
  `canceled_at` DATETIME(3) NULL,
  `source_attributes` JSON NULL,
  `merchant_ref` VARCHAR(64) NULL,
  `batch_id` VARCHAR(100) NULL,
  PRIMARY KEY (`transaction_id`),
  UNIQUE KEY `uk_pg_transaction_01` (`pg_id`, `payment_id`),
  UNIQUE KEY `uk_pg_transaction_02` (`cancel_id`),
  KEY `idx_pg_transaction_01` (`pg_id`, `batch_id`),
  CONSTRAINT `chk_pg_transaction_01` CHECK (amount_krw>0),
  CONSTRAINT `chk_pg_transaction_02` CHECK (source_revision>=1),
  CONSTRAINT `chk_pg_transaction_03` CHECK (status IN ('APPROVED','CANCELED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `pg_db`.`pg_outbox` (
  `outbox_id` BIGINT NOT NULL AUTO_INCREMENT,
  `message_id` VARCHAR(100) NOT NULL,
  `merchant_key` BIGINT NOT NULL,
  `message_type` VARCHAR(32) NOT NULL,
  `payload` JSON NOT NULL,
  `payload_hash` CHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `attempt_count` INT UNSIGNED NOT NULL DEFAULT 0,
  `last_error` VARCHAR(500) NULL,
  `created_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`outbox_id`),
  UNIQUE KEY `uk_pg_outbox_01` (`message_id`),
  KEY `idx_pg_outbox_01` (`status`, `created_at`),
  CONSTRAINT `chk_pg_outbox_01` CHECK (status IN ('PENDING','ACKED','RETRY','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 02-foreign-keys.sql
ALTER TABLE `pg_db`.`pg_transaction`
  ADD CONSTRAINT `fk_pg_transaction_6fdf522f` FOREIGN KEY (`merchant_key`)
  REFERENCES `pg_db`.`pg_merchant` (`merchant_key`);

ALTER TABLE `pg_db`.`pg_transaction`
  ADD CONSTRAINT `fk_pg_transaction_f604a3ce` FOREIGN KEY (`merchant_key`, `pg_id`)
  REFERENCES `pg_db`.`pg_merchant` (`merchant_key`, `pg_id`);

ALTER TABLE `pg_db`.`pg_outbox`
  ADD CONSTRAINT `fk_pg_outbox_6fdf522f` FOREIGN KEY (`merchant_key`)
  REFERENCES `pg_db`.`pg_merchant` (`merchant_key`);
