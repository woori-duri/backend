-- platform MySQL 8.4 초기화 SQL: 데이터베이스, 테이블, 외래키 순서로 실행합니다.
-- 새 데이터 볼륨을 초기화할 때 한 번 실행합니다.

SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';

-- 00-create-databases.sql
CREATE DATABASE IF NOT EXISTS `platform_db`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 01-tables.sql
CREATE TABLE `platform_db`.`platform_company` (
  `platform_key` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_id` VARCHAR(64) NOT NULL,
  `platform_code` VARCHAR(64) NOT NULL,
  `platform_name` VARCHAR(100) NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `pg_merchant_id` VARCHAR(64) NOT NULL,
  `fee_account_snapshot` JSON NOT NULL,
  `industry_code` VARCHAR(32) NOT NULL,
  PRIMARY KEY (`platform_key`),
  UNIQUE KEY `uk_platform_company_01` (`platform_id`),
  UNIQUE KEY `uk_platform_company_02` (`platform_code`)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `platform_db`.`platform_seller` (
  `seller_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_key` BIGINT NOT NULL,
  `merchant_external_id` VARCHAR(64) NOT NULL,
  `merchant_code` VARCHAR(64) NOT NULL,
  `seller_name` VARCHAR(100) NOT NULL,
  `account_snapshot` JSON NOT NULL,
  `business_no` VARCHAR(20) NOT NULL,
  PRIMARY KEY (`seller_id`),
  UNIQUE KEY `uk_platform_seller_01` (`platform_key`, `merchant_external_id`),
  UNIQUE KEY `uk_platform_seller_02` (`platform_key`, `seller_id`),
  UNIQUE KEY `uk_platform_seller_03` (`platform_key`, `merchant_code`)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `platform_db`.`platform_trade` (
  `trade_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_key` BIGINT NOT NULL,
  `seller_id` BIGINT NOT NULL,
  `order_id` VARCHAR(64) NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `pg_payment_id` VARCHAR(100) NULL,
  `amount_krw` DECIMAL(19,0) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `service_completed_at` DATETIME(3) NULL,
  `contract_snapshot` JSON NOT NULL,
  `analysis_snapshot` JSON NULL,
  `source_revision` INT UNSIGNED NOT NULL,
  `created_at` DATETIME(3) NOT NULL,
  `cancel_request_id` VARCHAR(64) NULL,
  `cancel_status` VARCHAR(24) NOT NULL DEFAULT 'NONE',
  `cancel_reason` TEXT NULL,
  `cancel_requested_at` DATETIME(3) NULL,
  `pg_cancel_ref` VARCHAR(64) NULL,
  `completion_event` VARCHAR(32) NULL,
  `hold_status` VARCHAR(16) NOT NULL DEFAULT 'CLEAR',
  PRIMARY KEY (`trade_id`),
  UNIQUE KEY `uk_platform_trade_01` (`platform_key`, `order_id`),
  UNIQUE KEY `uk_platform_trade_02` (`cancel_request_id`),
  CONSTRAINT `chk_platform_trade_01` CHECK (hold_status IN ('CLEAR','HELD')),
  CONSTRAINT `chk_platform_trade_02` CHECK (amount_krw>0),
  CONSTRAINT `chk_platform_trade_03` CHECK (source_revision>=1),
  CONSTRAINT `chk_platform_trade_04` CHECK (cancel_status IN ('NONE','REQUESTED','CONFIRMED','REJECTED')),
  CONSTRAINT `chk_platform_trade_05` CHECK (status IN ('CREATED','PAID','COMPLETED','CANCELED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `platform_db`.`platform_outbox` (
  `outbox_id` BIGINT NOT NULL AUTO_INCREMENT,
  `message_id` VARCHAR(100) NOT NULL,
  `platform_key` BIGINT NOT NULL,
  `message_type` VARCHAR(32) NOT NULL,
  `payload` JSON NOT NULL,
  `payload_hash` CHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `attempt_count` INT UNSIGNED NOT NULL DEFAULT 0,
  `last_error` VARCHAR(500) NULL,
  `created_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`outbox_id`),
  UNIQUE KEY `uk_platform_outbox_01` (`message_id`),
  KEY `idx_platform_outbox_01` (`status`, `created_at`),
  CONSTRAINT `chk_platform_outbox_01` CHECK (status IN ('PENDING','ACKED','RETRY','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 02-foreign-keys.sql
ALTER TABLE `platform_db`.`platform_seller`
  ADD CONSTRAINT `fk_platform_seller_38d6a9a3` FOREIGN KEY (`platform_key`)
  REFERENCES `platform_db`.`platform_company` (`platform_key`);

ALTER TABLE `platform_db`.`platform_trade`
  ADD CONSTRAINT `fk_platform_trade_38d6a9a3` FOREIGN KEY (`platform_key`)
  REFERENCES `platform_db`.`platform_company` (`platform_key`);

ALTER TABLE `platform_db`.`platform_trade`
  ADD CONSTRAINT `fk_platform_trade_7e227e97` FOREIGN KEY (`seller_id`)
  REFERENCES `platform_db`.`platform_seller` (`seller_id`);

ALTER TABLE `platform_db`.`platform_trade`
  ADD CONSTRAINT `fk_platform_trade_82ade506` FOREIGN KEY (`platform_key`, `seller_id`)
  REFERENCES `platform_db`.`platform_seller` (`platform_key`, `seller_id`);

ALTER TABLE `platform_db`.`platform_outbox`
  ADD CONSTRAINT `fk_platform_outbox_38d6a9a3` FOREIGN KEY (`platform_key`)
  REFERENCES `platform_db`.`platform_company` (`platform_key`);
