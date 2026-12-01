-- 7-1. DB명세서 기준 | MySQL 8.4 | 신규 빈 DB에 1회 실행
CREATE DATABASE IF NOT EXISTS `platform_db` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `platform_db`;
SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- platform_company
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
  UNIQUE (platform_id),
  UNIQUE (platform_code)
) ENGINE=InnoDB;

-- platform_seller
CREATE TABLE `platform_db`.`platform_seller` (
  `seller_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_key` BIGINT NOT NULL,
  `merchant_external_id` VARCHAR(64) NOT NULL,
  `merchant_code` VARCHAR(64) NOT NULL,
  `seller_name` VARCHAR(100) NOT NULL,
  `account_snapshot` JSON NOT NULL,
  `business_no` VARCHAR(20) NOT NULL,
  PRIMARY KEY (`seller_id`),
  UNIQUE (platform_key,merchant_external_id),
  UNIQUE (platform_key,seller_id),
  UNIQUE (platform_key,merchant_code)
) ENGINE=InnoDB;

-- platform_trade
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
  UNIQUE (platform_key,order_id),
  UNIQUE (cancel_request_id),
  CHECK (hold_status IN ('CLEAR','HELD')),
  CHECK (amount_krw>0),
  CHECK (source_revision>=1),
  CHECK (cancel_status IN ('NONE','REQUESTED','CONFIRMED','REJECTED')),
  CHECK (status IN ('CREATED','PAID','COMPLETED','CANCELED'))
) ENGINE=InnoDB;

-- platform_outbox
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
  UNIQUE (message_id),
  INDEX (status,created_at),
  CHECK (status IN ('PENDING','ACKED','RETRY','REJECTED'))
) ENGINE=InnoDB;

ALTER TABLE `platform_db`.`platform_seller` ADD CONSTRAINT `fk_platform_seller_1` FOREIGN KEY (`platform_key`) REFERENCES `platform_db`.`platform_company` (`platform_key`);
ALTER TABLE `platform_db`.`platform_trade` ADD CONSTRAINT `fk_platform_trade_1` FOREIGN KEY (`platform_key`) REFERENCES `platform_db`.`platform_company` (`platform_key`);
ALTER TABLE `platform_db`.`platform_trade` ADD CONSTRAINT `fk_platform_trade_2` FOREIGN KEY (`seller_id`) REFERENCES `platform_db`.`platform_seller` (`seller_id`);
ALTER TABLE `platform_db`.`platform_trade` ADD CONSTRAINT `fk_platform_trade_3` FOREIGN KEY (`platform_key`, `seller_id`) REFERENCES `platform_db`.`platform_seller` (`platform_key`, `seller_id`);
ALTER TABLE `platform_db`.`platform_outbox` ADD CONSTRAINT `fk_platform_outbox_1` FOREIGN KEY (`platform_key`) REFERENCES `platform_db`.`platform_company` (`platform_key`);

-- 담당자: 최종관
-- 날짜: 2026-11-30
-- 기능: 은행 환불 회신의 수신 내역을 은행 메시지 ID별로 저장합니다.
CREATE TABLE IF NOT EXISTS `platform_db`.bank_refund_reply_inbox (
    bank_message_id BIGINT NOT NULL,
    peer_id VARCHAR(64) NOT NULL,
    message_type VARCHAR(32) NOT NULL,
    external_id VARCHAR(100) NOT NULL,
    payload JSON NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    received_at DATETIME(3) NOT NULL,
    PRIMARY KEY (bank_message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
