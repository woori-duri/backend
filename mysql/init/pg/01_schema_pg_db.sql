-- 7-1. DB명세서 기준 | MySQL 8.4 | 신규 빈 DB에 1회 실행
CREATE DATABASE IF NOT EXISTS `pg_db` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `pg_db`;
SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- pg_merchant
CREATE TABLE `pg_db`.`pg_merchant` (
  `merchant_key` BIGINT NOT NULL AUTO_INCREMENT,
  `pg_id` VARCHAR(64) NOT NULL,
  `pg_merchant_id` VARCHAR(64) NOT NULL,
  `platform_ref` VARCHAR(64) NOT NULL,
  `platform_code` VARCHAR(64) NOT NULL,
  `bank_fund_account_ref` VARCHAR(64) NOT NULL,
  PRIMARY KEY (`merchant_key`),
  UNIQUE (pg_id,pg_merchant_id),
  UNIQUE (merchant_key,pg_id)
) ENGINE=InnoDB;

-- pg_transaction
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
  UNIQUE (pg_id,payment_id),
  UNIQUE (cancel_id),
  INDEX (pg_id,batch_id),
  CHECK (amount_krw>0),
  CHECK (source_revision>=1),
  CHECK (status IN ('APPROVED','CANCELED'))
) ENGINE=InnoDB;

-- pg_outbox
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
  UNIQUE (message_id),
  INDEX (status,created_at),
  CHECK (status IN ('PENDING','ACKED','RETRY','REJECTED'))
) ENGINE=InnoDB;

ALTER TABLE `pg_db`.`pg_transaction` ADD CONSTRAINT `fk_pg_transaction_1` FOREIGN KEY (`merchant_key`) REFERENCES `pg_db`.`pg_merchant` (`merchant_key`);
ALTER TABLE `pg_db`.`pg_transaction` ADD CONSTRAINT `fk_pg_transaction_2` FOREIGN KEY (`merchant_key`, `pg_id`) REFERENCES `pg_db`.`pg_merchant` (`merchant_key`, `pg_id`);
ALTER TABLE `pg_db`.`pg_outbox` ADD CONSTRAINT `fk_pg_outbox_1` FOREIGN KEY (`merchant_key`) REFERENCES `pg_db`.`pg_merchant` (`merchant_key`);

-- pg_funding_account (7-1. DB명세서, PG 모의 자금 관리)
CREATE TABLE `pg_db`.`pg_funding_account` (
  `account_id` BIGINT NOT NULL AUTO_INCREMENT,
  `account_number` VARCHAR(64) NOT NULL,
  `currency` CHAR(3) NOT NULL,
  `balance` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `updated_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`account_id`),
  UNIQUE (account_number),
  CHECK (currency='KRW' AND balance>=0)
) ENGINE=InnoDB;

-- pg_fund_transaction (초기 미적재, 실제 모의 자금 처리 시 생성)
CREATE TABLE `pg_db`.`pg_fund_transaction` (
  `transaction_id` BIGINT NOT NULL AUTO_INCREMENT,
  `account_id` BIGINT NOT NULL,
  `pg_id` VARCHAR(64) NULL,
  `transaction_type` VARCHAR(24) NOT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `balance_after` DECIMAL(19,0) NOT NULL,
  `batch_id` VARCHAR(100) NULL,
  `payment_id` VARCHAR(100) NULL,
  `bank_transaction_ref` VARCHAR(100) NULL,
  `event_key` VARCHAR(200) NOT NULL,
  `occurred_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`transaction_id`),
  UNIQUE (event_key),
  INDEX (account_id,occurred_at),
  CHECK (amount>0 AND balance_after>=0),
  CONSTRAINT `fk_pg_fund_transaction_1` FOREIGN KEY (`account_id`) REFERENCES `pg_db`.`pg_funding_account` (`account_id`)
) ENGINE=InnoDB;

-- 담당자: 최종관
-- 날짜: 2026-11-30
-- 기능: 은행 환불 회신의 수신 내역을 은행 메시지 ID별로 저장합니다.
CREATE TABLE IF NOT EXISTS `pg_db`.bank_refund_reply_inbox (
    bank_message_id BIGINT NOT NULL,
    peer_id VARCHAR(64) NOT NULL,
    message_type VARCHAR(32) NOT NULL,
    external_id VARCHAR(100) NOT NULL,
    payload JSON NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    received_at DATETIME(3) NOT NULL,
    PRIMARY KEY (bank_message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
