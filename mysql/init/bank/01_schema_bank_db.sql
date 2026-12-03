-- 7-2. DB명세서 기준 | bank MySQL 8.4 초기화 SQL: 데이터베이스 → 테이블 → 외래키 순서.
-- 새 개발용 데이터 볼륨에 1회 실행. 기존 DB 마이그레이션용 아님.

SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';

-- 00-create-databases.sql
CREATE DATABASE IF NOT EXISTS `bank_settlement_db`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE DATABASE IF NOT EXISTS `bank_analytics_db`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE DATABASE IF NOT EXISTS `bank_interface_db`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE DATABASE IF NOT EXISTS `bank_core_db`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 01-settlement-tables.sql
CREATE TABLE `bank_settlement_db`.`settlement_request` (
  `request_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_id` BIGINT NOT NULL,
  `external_request_id` VARCHAR(100) NOT NULL,
  `received_at` DATETIME(3) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  PRIMARY KEY (`request_id`),
  UNIQUE KEY `uk_settlement_request_01` (platform_id,external_request_id),
  CONSTRAINT `chk_settlement_request_01` CHECK (status IN ('RECEIVED','PROCESSING','COMPLETED','HELD'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`trade_reconciliations` (
  `trade_reconciliation_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_order_id` BIGINT NOT NULL,
  `pg_payment_id` BIGINT NULL,
  `trade_status` VARCHAR(30) NOT NULL,
  `trade_reason` VARCHAR(500) NULL,
  `platform_pg_expected_amount` DECIMAL(19,0) NULL,
  `pg_approved_amount` DECIMAL(19,0) NULL,
  `platform_pg_cancelled_amount` DECIMAL(19,0) NULL,
  `pg_cancelled_amount` DECIMAL(19,0) NULL,
  `input_snapshot` JSON NOT NULL,
  `checked_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`trade_reconciliation_id`),
  UNIQUE KEY `uk_trade_reconciliations_01` (platform_order_id),
  UNIQUE KEY `uk_trade_reconciliations_02` (pg_payment_id),
  CONSTRAINT `chk_trade_reconciliations_01` CHECK (trade_status IN ('PENDING','WAITING_DATA','PROCESSING','MATCHED','MISMATCHED')),
  CONSTRAINT `chk_trade_reconciliations_02` CHECK (trade_status<>'MATCHED' OR (pg_payment_id IS NOT NULL AND platform_pg_expected_amount IS NOT NULL AND pg_approved_amount IS NOT NULL AND platform_pg_expected_amount=pg_approved_amount AND platform_pg_cancelled_amount IS NOT NULL AND pg_cancelled_amount IS NOT NULL AND platform_pg_cancelled_amount=pg_cancelled_amount))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`seller_settlement_items` (
  `seller_settlement_item_id` BIGINT NOT NULL AUTO_INCREMENT,
  `trade_reconciliation_id` BIGINT NOT NULL,
  `contract_id` BIGINT NULL COMMENT '아이템 생성 시 같은 플랫폼·입점사의 단일 APPROVED 계약 연결. 미확인·중복은 NULL 및 자격 HELD',
  `eligibility_status` VARCHAR(30) NOT NULL,
  `eligibility_reason` VARCHAR(500) NULL,
  `qualified_at` DATETIME(3) NULL,
  `scheduled_payout_date` DATE NULL,
  `calculation_status` VARCHAR(20) NOT NULL,
  `settlement_base_amount` DECIMAL(19,0) NULL,
  `platform_fee_amount` DECIMAL(19,0) NOT NULL,
  `seller_discount_burden_amount` DECIMAL(19,0) NULL,
  `seller_pg_fee_burden_amount` DECIMAL(19,0) NULL,
  `seller_settlement_amount` DECIMAL(19,0) NULL,
  `calculation_reason` VARCHAR(500) NULL,
  `input_snapshot` JSON NOT NULL,
  `checked_at` DATETIME(3) NOT NULL,
  `request_id` BIGINT NOT NULL,
  `merchant_id` BIGINT NULL,
  `approval_status` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `approved_at` DATETIME(3) NULL,
  `approval_mode` VARCHAR(16) NULL,
  `scheduled_at` DATETIME(3) NULL,
  `platform_payout_amount` DECIMAL(19,0) NULL,
  PRIMARY KEY (`seller_settlement_item_id`),
  UNIQUE KEY `uk_seller_settlement_items_01` (trade_reconciliation_id),
  KEY `idx_seller_settlement_items_01` (approval_status,scheduled_at),
  CONSTRAINT `chk_seller_settlement_items_01` CHECK (approval_status IN ('PENDING','APPROVED','HELD','CANCELED')),
  CONSTRAINT `chk_seller_settlement_items_02` CHECK (approval_status <> 'APPROVED' OR (approved_at IS NOT NULL AND scheduled_at IS NOT NULL AND qualified_at IS NOT NULL AND scheduled_payout_date IS NOT NULL AND approval_mode IS NOT NULL AND contract_id IS NOT NULL AND merchant_id IS NOT NULL AND eligibility_status='ELIGIBLE' AND calculation_status='CALCULATED' AND settlement_base_amount IS NOT NULL AND platform_fee_amount IS NOT NULL AND seller_discount_burden_amount=0 AND seller_discount_burden_amount IS NOT NULL AND seller_pg_fee_burden_amount=0 AND seller_pg_fee_burden_amount IS NOT NULL AND seller_settlement_amount IS NOT NULL AND platform_payout_amount IS NOT NULL AND seller_settlement_amount>=0 AND platform_payout_amount>=0 AND platform_payout_amount=platform_fee_amount AND seller_settlement_amount+platform_payout_amount=settlement_base_amount)),
  CONSTRAINT `chk_seller_settlement_items_03` CHECK (eligibility_status IN ('PENDING','WAITING_TRADE','WAITING_PAYMENT','WAITING_USAGE','ELIGIBLE','HELD','EXCLUDED')),
  CONSTRAINT `chk_seller_settlement_items_04` CHECK (calculation_status IN ('PENDING','CALCULATED','BLOCKED')),
  CONSTRAINT `chk_seller_settlement_items_05` CHECK (approval_mode IN ('AUTO','MANUAL'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`pg_settlement_reconciliations` (
  `pg_settlement_reconciliation_id` BIGINT NOT NULL AUTO_INCREMENT,
  `batch_item_id` BIGINT NOT NULL,
  `calculated_pg_expected_amount` DECIMAL(19,0) NULL,
  `statement_pg_settlement_amount` DECIMAL(19,0) NULL,
  `calculated_pg_fee_amount` DECIMAL(19,0) NULL,
  `statement_pg_fee_amount` DECIMAL(19,0) NULL,
  `status` VARCHAR(30) NOT NULL,
  `reason` VARCHAR(500) NULL,
  `input_snapshot` JSON NOT NULL,
  `checked_at` DATETIME(3) NOT NULL,
  `payment_record_id` BIGINT NULL,
  PRIMARY KEY (`pg_settlement_reconciliation_id`),
  UNIQUE KEY `uk_pg_settlement_reconciliations_01` (batch_item_id),
  CONSTRAINT `chk_pg_settlement_reconciliations_01` CHECK (status IN ('PENDING','WAITING_DATA','MATCHED','MISMATCHED','HELD')),
  CONSTRAINT `chk_pg_settlement_reconciliations_02` CHECK (status<>'MATCHED' OR (payment_record_id IS NOT NULL AND calculated_pg_expected_amount IS NOT NULL AND statement_pg_settlement_amount IS NOT NULL AND calculated_pg_expected_amount=statement_pg_settlement_amount AND calculated_pg_fee_amount IS NOT NULL AND calculated_pg_fee_amount=0 AND statement_pg_fee_amount IS NOT NULL AND statement_pg_fee_amount=0))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`pg_deposit_reconciliations` (
  `pg_deposit_reconciliation_id` BIGINT NOT NULL AUTO_INCREMENT,
  `batch_record_id` BIGINT NOT NULL,
  `statement_pg_payout_amount` DECIMAL(19,0) NULL,
  `verified_bank_deposit_amount` DECIMAL(19,0) NULL,
  `core_posted_amount` DECIMAL(19,0) NULL,
  `deposit_status` VARCHAR(30) NOT NULL,
  `deposit_reason` VARCHAR(500) NULL,
  `source_evidence` JSON NOT NULL,
  `checked_at` DATETIME(3) NOT NULL,
  `deposit_id` BIGINT NULL,
  PRIMARY KEY (`pg_deposit_reconciliation_id`),
  UNIQUE KEY `uk_pg_deposit_reconciliations_01` (batch_record_id),
  UNIQUE KEY `uk_pg_deposit_reconciliations_02` (deposit_id),
  CONSTRAINT `chk_pg_deposit_reconciliations_01` CHECK (deposit_status IN ('PENDING','WAITING_DEPOSIT','WAITING_CORE','MATCHED','MISMATCHED')),
  CONSTRAINT `chk_pg_deposit_reconciliations_02` CHECK (deposit_status<>'MATCHED' OR (deposit_id IS NOT NULL AND statement_pg_payout_amount IS NOT NULL AND verified_bank_deposit_amount IS NOT NULL AND core_posted_amount IS NOT NULL AND statement_pg_payout_amount=verified_bank_deposit_amount AND core_posted_amount=verified_bank_deposit_amount))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`payout_checks` (
  `payout_check_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_id` BIGINT NOT NULL,
  `seller_id` BIGINT NOT NULL,
  `scheduled_payout_date` DATE NOT NULL,
  `seller_planned_payout_amount` DECIMAL(19,0) NOT NULL,
  `available_pg_fund_amount` DECIMAL(19,0) NULL,
  `fund_check_status` VARCHAR(30) NOT NULL,
  `seller_check_status` VARCHAR(20) NOT NULL,
  `duplicate_check_status` VARCHAR(20) NOT NULL,
  `hold_check_status` VARCHAR(20) NOT NULL,
  `payout_status` VARCHAR(20) NOT NULL,
  `reason_codes` JSON NOT NULL,
  `reason_detail` VARCHAR(1000) NULL,
  `input_snapshot` JSON NOT NULL,
  `checked_at` DATETIME(3) NOT NULL,
  `seller_settlement_item_id` BIGINT NOT NULL,
  PRIMARY KEY (`payout_check_id`),
  UNIQUE KEY `uk_payout_checks_01` (seller_settlement_item_id),
  CONSTRAINT `chk_payout_checks_01` CHECK (payout_status IN ('PENDING','PAYABLE','WAITING','HELD','EXCLUDED')),
  CONSTRAINT `chk_payout_checks_02` CHECK (payout_status<>'PAYABLE' OR (fund_check_status='SUFFICIENT' AND seller_check_status='VALID' AND duplicate_check_status='CLEAR' AND hold_check_status='CLEAR' AND seller_planned_payout_amount>0))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`settlement_payout_instruction` (
  `payout_id` BIGINT NOT NULL AUTO_INCREMENT,
  `seller_settlement_item_id` BIGINT NOT NULL,
  `deposit_id` BIGINT NOT NULL,
  `settlement_account_id` BIGINT NOT NULL,
  `from_account_id` BIGINT NOT NULL,
  `to_account_id` BIGINT NOT NULL,
  `recipient_type` VARCHAR(20) NOT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `scheduled_at` DATETIME(3) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `reserved_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `created_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`payout_id`),
  UNIQUE KEY `uk_settlement_payout_instruction_01` (seller_settlement_item_id,recipient_type),
  KEY `idx_settlement_payout_instruction_01` (status,scheduled_at),
  CONSTRAINT `chk_settlement_payout_instruction_01` CHECK (recipient_type IN ('MERCHANT','PLATFORM')),
  CONSTRAINT `chk_settlement_payout_instruction_02` CHECK (status IN ('SCHEDULED','RESERVED','PAID','CANCELED','HELD')),
  CONSTRAINT `chk_settlement_payout_instruction_03` CHECK (amount>0 AND ((status='RESERVED' AND reserved_amount=amount) OR (status<>'RESERVED' AND reserved_amount=0)))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`settlement_refund` (
  `refund_id` BIGINT NOT NULL AUTO_INCREMENT,
  `payment_record_id` BIGINT NOT NULL,
  `order_record_id` BIGINT NULL,
  `platform_message_id` BIGINT NULL,
  `pg_message_id` BIGINT NULL,
  `pg_result_message_id` BIGINT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `status` VARCHAR(24) NOT NULL,
  `reason` VARCHAR(500) NULL,
  `requested_at` DATETIME(3) NOT NULL,
  `updated_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`refund_id`),
  UNIQUE KEY `uk_settlement_refund_01` (payment_record_id),
  CONSTRAINT `chk_settlement_refund_01` CHECK (amount>0),
  CONSTRAINT `chk_settlement_refund_02` CHECK (status IN ('REQUESTED','HELD','APPROVED','BANK_RETURNED','COMPLETED','REJECTED')),
  CONSTRAINT `chk_settlement_refund_03` CHECK (status<>'COMPLETED' OR pg_result_message_id IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`settlement_event` (
  `event_id` BIGINT NOT NULL AUTO_INCREMENT,
  `actor_id` BIGINT NULL,
  `entity_type` VARCHAR(40) NOT NULL,
  `entity_id` BIGINT NOT NULL,
  `event_type` VARCHAR(40) NOT NULL,
  `event_key` VARCHAR(128) NOT NULL,
  `evidence` JSON NOT NULL,
  `occurred_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`event_id`),
  UNIQUE KEY `uk_settlement_event_01` (event_key),
  KEY `idx_settlement_event_01` (entity_type,entity_id,occurred_at),
  KEY `idx_settlement_event_02` (occurred_at,event_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`industry` (
  `industry_id` BIGINT NOT NULL AUTO_INCREMENT,
  `industry_code` VARCHAR(32) NOT NULL,
  `industry_name` VARCHAR(100) NOT NULL,
  `is_active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (`industry_id`),
  UNIQUE KEY `uk_industry_01` (industry_code),
  CONSTRAINT `chk_industry_01` CHECK (is_active IN (0,1))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`law` (
  `law_id` BIGINT NOT NULL AUTO_INCREMENT,
  `category` VARCHAR(32) NOT NULL,
  `law_type` VARCHAR(32) NOT NULL,
  `law_name` VARCHAR(255) NOT NULL,
  `provision` VARCHAR(255) NOT NULL,
  `version_label` VARCHAR(128) NOT NULL,
  `effective_from` DATE NOT NULL,
  `source_text` LONGTEXT NOT NULL,
  `source_url` VARCHAR(2048) NOT NULL,
  `verified_at` DATE NULL,
  PRIMARY KEY (`law_id`),
  UNIQUE KEY `uk_law_01` (category,law_type,law_name,provision,version_label)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`industry_template` (
  `template_id` BIGINT NOT NULL AUTO_INCREMENT,
  `industry_id` BIGINT NOT NULL,
  `version` VARCHAR(64) NOT NULL,
  `status` VARCHAR(20) NOT NULL,
  `approved_by` BIGINT NULL,
  `approved_at` DATETIME(3) NULL,
  `rejection_reason` VARCHAR(500) NULL,
  `recipients` JSON NOT NULL,
  `fee_policy` JSON NOT NULL,
  `confirm_rule` JSON NOT NULL,
  `settlement_cycle` JSON NOT NULL,
  `refund_policy` JSON NULL COMMENT '저장·제공 전용 일수별 수수료율 목록(days, fee_rate_percent). 정산·환불 계산에 미적용',
  `custom_fields` JSON NOT NULL,
  `law_refs` JSON NOT NULL,
  PRIMARY KEY (`template_id`),
  UNIQUE KEY `uk_industry_template_01` (industry_id,version),
  CONSTRAINT `chk_industry_template_01` CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED')),
  CONSTRAINT `chk_industry_template_02` CHECK (status <> 'APPROVED' OR (approved_by IS NOT NULL AND approved_at IS NOT NULL)),
  CONSTRAINT `chk_industry_template_03` CHECK (status <> 'REJECTED' OR rejection_reason IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`user_account` (
  `user_id` BIGINT NOT NULL AUTO_INCREMENT,
  `username` VARCHAR(64) NOT NULL,
  `password_hash` VARCHAR(255) NOT NULL,
  `role` VARCHAR(32) NOT NULL,
  `is_active` TINYINT(1) NOT NULL DEFAULT 1,
  `created_at` DATETIME(3) NOT NULL,
  `platform_id` BIGINT NULL,
  `merchant_id` BIGINT NULL,
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `uk_user_account_01` (username),
  CONSTRAINT `chk_user_account_01` CHECK (is_active IN (0,1)),
  CONSTRAINT `chk_user_account_02` CHECK (role IN ('BANK_ADMIN','PLATFORM','MERCHANT')),
  CONSTRAINT `chk_user_account_03` CHECK ((role='BANK_ADMIN' AND platform_id IS NULL AND merchant_id IS NULL) OR (role='PLATFORM' AND platform_id IS NOT NULL AND merchant_id IS NULL) OR (role='MERCHANT' AND platform_id IS NULL AND merchant_id IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`platform` (
  `platform_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_code` VARCHAR(64) NOT NULL,
  `platform_name` VARCHAR(100) NOT NULL,
  `industry_id` BIGINT NOT NULL,
  `settlement_account_id` BIGINT NULL,
  `status` VARCHAR(20) NOT NULL,
  `created_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`platform_id`),
  UNIQUE KEY `uk_platform_01` (platform_code),
  CONSTRAINT `chk_platform_01` CHECK (status IN ('DRAFT','ACTIVE','SUSPENDED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`platform_template` (
  `platform_template_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_id` BIGINT NOT NULL,
  `industry_template_id` BIGINT NOT NULL,
  `version` VARCHAR(64) NOT NULL,
  `status` VARCHAR(20) NOT NULL,
  `override_fields` JSON NOT NULL,
  `final_fields` JSON NOT NULL,
  `hold_policy` JSON NULL COMMENT '저장·제공 전용 보류 설정. 정산 판단·지급액 계산에 미적용',
  `approved_by` BIGINT NULL,
  `approved_at` DATETIME(3) NULL,
  `rejection_reason` VARCHAR(500) NULL,
  `created_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`platform_template_id`),
  UNIQUE KEY `uk_platform_template_01` (platform_id,version),
  UNIQUE KEY `uk_platform_template_02` (platform_id,platform_template_id),
  CONSTRAINT `chk_platform_template_01` CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED')),
  CONSTRAINT `chk_platform_template_02` CHECK (status <> 'APPROVED' OR (approved_by IS NOT NULL AND approved_at IS NOT NULL)),
  CONSTRAINT `chk_platform_template_03` CHECK (status <> 'REJECTED' OR rejection_reason IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`merchant` (
  `merchant_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_id` BIGINT NOT NULL,
  `external_merchant_id` VARCHAR(64) NOT NULL,
  `merchant_code` VARCHAR(64) NOT NULL,
  `merchant_name` VARCHAR(100) NOT NULL,
  `settlement_account_id` BIGINT NULL,
  `status` VARCHAR(20) NOT NULL,
  `created_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`merchant_id`),
  UNIQUE KEY `uk_merchant_01` (platform_id,external_merchant_id),
  UNIQUE KEY `uk_merchant_02` (platform_id,merchant_id),
  UNIQUE KEY `uk_merchant_03` (platform_id,merchant_code),
  CONSTRAINT `chk_merchant_01` CHECK (status IN ('DRAFT','ACTIVE','SUSPENDED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_settlement_db`.`settlement_account` (
  `account_id` BIGINT NOT NULL AUTO_INCREMENT,
  `owner_type` VARCHAR(20) NOT NULL,
  `bank_code` VARCHAR(16) NOT NULL,
  `bank_name` VARCHAR(100) NOT NULL,
  `account_number` VARBINARY(512) NOT NULL,
  `account_holder` VARCHAR(100) NOT NULL,
  `is_verified` TINYINT(1) NOT NULL DEFAULT 0,
  `status` VARCHAR(20) NOT NULL,
  `created_at` DATETIME(3) NOT NULL,
  `platform_id` BIGINT NULL,
  `merchant_id` BIGINT NULL,
  `core_account_id` BIGINT NULL,
  PRIMARY KEY (`account_id`),
  CONSTRAINT `chk_settlement_account_01` CHECK (is_verified IN (0,1)),
  CONSTRAINT `chk_settlement_account_02` CHECK ((owner_type='PLATFORM' AND platform_id IS NOT NULL AND merchant_id IS NULL) OR (owner_type='MERCHANT' AND merchant_id IS NOT NULL AND platform_id IS NULL)),
  CONSTRAINT `chk_settlement_account_03` CHECK (is_verified=0 OR core_account_id IS NOT NULL),
  CONSTRAINT `chk_settlement_account_04` CHECK (status IN ('ACTIVE','INACTIVE'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 아이템 생성 시 현재 단일 APPROVED 계약을 연결하고 연결된 contract_id는 자동 교체하지 않는다.
-- 승인 계약 미확인·중복이면 contract_id=NULL, 자격 HELD, 계산 BLOCKED 및 사유를 저장한다.
-- 계약 미확인 항목의 계약 연결은 추후 명시적 재심사에서 수행한다.
-- 승인 서비스는 merchant 행을 잠근 트랜잭션에서 기존 APPROVED를 RETIRED로 전환하고
-- 새 판본을 승인한다. 플랫폼·입점사별 APPROVED 최대 1건은 이 승인 절차로 보장한다.
-- 지급액은 원금-플랫폼 수수료이며 refund_policy/hold_policy는 저장·제공만 한다.
CREATE TABLE `bank_settlement_db`.`platform_merchant_contract` (
  `contract_id` BIGINT NOT NULL AUTO_INCREMENT,
  `platform_id` BIGINT NOT NULL,
  `platform_template_id` BIGINT NOT NULL,
  `contract_version` VARCHAR(64) NOT NULL,
  `fee_bps` INT UNSIGNED NULL COMMENT '확정 수수료율. 1퍼센트=100bp',
  `recipients` JSON NULL,
  `confirm_rule` JSON NULL COMMENT '정산 시작 기준: trigger_source, event, days',
  `settlement_cycle` JSON NULL COMMENT 'qualified_at 기준 지급 조건: payout_days, day_basis',
  `refund_policy` JSON NULL COMMENT '저장·제공 전용 일수별 수수료율 목록(days, fee_rate_percent). 정산·환불 계산에 미적용',
  `hold_policy` JSON NULL COMMENT '저장·제공 전용 보류 설정. 정산 판단·지급액 계산에 미적용',
  `custom_fields` JSON NULL,
  `reviewed_by` BIGINT NULL,
  `reviewed_at` DATETIME(3) NULL,
  `created_at` DATETIME(3) NOT NULL,
  `merchant_id` BIGINT NOT NULL,
  `status` VARCHAR(20) NOT NULL,
  PRIMARY KEY (`contract_id`),
  UNIQUE KEY `uk_platform_merchant_contract_01` (platform_id,merchant_id,contract_version),
  KEY `idx_platform_merchant_contract_01` (platform_id,merchant_id,status),
  CONSTRAINT `chk_platform_merchant_contract_02` CHECK (fee_bps<=10000),
  CONSTRAINT `chk_platform_merchant_contract_03` CHECK (status <> 'APPROVED' OR (reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL AND fee_bps IS NOT NULL AND recipients IS NOT NULL AND confirm_rule IS NOT NULL AND settlement_cycle IS NOT NULL AND custom_fields IS NOT NULL)),
  CONSTRAINT `chk_platform_merchant_contract_04` CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','RETIRED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 02-analytics-tables.sql
CREATE TABLE `bank_analytics_db`.`analytics_payment` (
  `payment_record_id` BIGINT NOT NULL,
  `industry` VARCHAR(32) NULL,
  `source_lineage` JSON NULL,
  `source_revision` INT UNSIGNED NOT NULL,
  `loaded_at` DATETIME(3) NOT NULL,
  `platform_id` VARCHAR(64) NOT NULL,
  `merchant_id` VARCHAR(64) NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `payment_id` VARCHAR(100) NOT NULL,
  `order_id` VARCHAR(64) NOT NULL,
  `payment_amount` DECIMAL(19,0) NOT NULL,
  `cancel_amount` DECIMAL(19,0) NOT NULL,
  `payment_status` VARCHAR(20) NOT NULL,
  `payment_method` VARCHAR(32) NULL,
  `card_issuer` VARCHAR(32) NULL,
  `card_acquirer` VARCHAR(32) NULL,
  `card_type` VARCHAR(16) NULL,
  `card_owner_type` VARCHAR(16) NULL,
  `installment_months` INT UNSIGNED NULL,
  `is_interest_free` TINYINT(1) NULL,
  `interest_payer` VARCHAR(32) NULL,
  `card_amount_krw` DECIMAL(19,0) NULL,
  `use_card_point` TINYINT(1) NULL,
  `easy_pay_provider` VARCHAR(32) NULL,
  `easy_pay_funding_type` VARCHAR(16) NULL,
  `easy_pay_amount_krw` DECIMAL(19,0) NULL,
  `easy_pay_discount_amount_krw` DECIMAL(19,0) NULL,
  `payment_at` DATETIME(3) NOT NULL,
  `canceled_at` DATETIME(3) NULL,
  `payment_date` DATE NOT NULL,
  `service_completed_at` DATETIME(3) NULL,
  `is_synthetic` TINYINT(1) NULL,
  `source_dataset_id` VARCHAR(128) NULL,
  `order_revision` INT UNSIGNED NULL,
  PRIMARY KEY (`payment_record_id`),
  UNIQUE KEY `uk_analytics_payment_01` (pg_id,payment_id),
  KEY `idx_analytics_payment_01` (platform_id,merchant_id,payment_date),
  CONSTRAINT `chk_analytics_payment_01` CHECK (is_synthetic IN (0,1))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_analytics_db`.`analytics_settlement` (
  `analytics_settlement_id` BIGINT NOT NULL AUTO_INCREMENT,
  `payout_id` BIGINT NOT NULL,
  `seller_settlement_item_id` BIGINT NOT NULL,
  `payment_record_id` BIGINT NULL,
  `platform_id` VARCHAR(64) NULL,
  `merchant_id` VARCHAR(64) NULL,
  `industry` VARCHAR(32) NULL,
  `recipient_type` VARCHAR(20) NULL,
  `contract_id` BIGINT NULL,
  `scheduled_amount` DECIMAL(19,0) NOT NULL,
  `paid_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `approved_at` DATETIME(3) NOT NULL,
  `scheduled_at` DATETIME(3) NOT NULL,
  `completed_at` DATETIME(3) NULL,
  `payout_status` VARCHAR(32) NOT NULL,
  `transfer_status` VARCHAR(16) NULL,
  `attempt_count` INT UNSIGNED NULL,
  `failure_reason` VARCHAR(500) NULL,
  `approval_mode` VARCHAR(16) NOT NULL,
  `loaded_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`analytics_settlement_id`),
  UNIQUE KEY `uk_analytics_settlement_01` (payout_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_analytics_db`.`analytics_deposit` (
  `analytics_deposit_id` BIGINT NOT NULL AUTO_INCREMENT,
  `deposit_id` BIGINT NOT NULL,
  `platform_id` VARCHAR(64) NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `fund_account_id` BIGINT NOT NULL,
  `external_deposit_id` VARCHAR(100) NOT NULL,
  `bank_transaction_ref` VARCHAR(100) NOT NULL,
  `deposit_amount` DECIMAL(19,0) NOT NULL,
  `reserved_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `paid_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `returned_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `payment_count` BIGINT NULL,
  `deposit_status` VARCHAR(16) NOT NULL,
  `reconciliation_status` VARCHAR(16) NOT NULL,
  `deposited_at` DATETIME(3) NULL,
  `unsettled_amount` DECIMAL(19,0) NULL,
  `available_amount` DECIMAL(19,0) NULL,
  `loaded_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`analytics_deposit_id`),
  UNIQUE KEY `uk_analytics_deposit_01` (deposit_id),
  UNIQUE KEY `uk_analytics_deposit_02` (bank_transaction_ref)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_analytics_db`.`analytics_merchant_daily` (
  `analytics_daily_id` BIGINT NOT NULL AUTO_INCREMENT,
  `merchant_id` VARCHAR(64) NOT NULL,
  `platform_id` VARCHAR(64) NOT NULL,
  `stat_date` DATE NOT NULL,
  `industry` VARCHAR(32) NULL,
  `gross_sales` DECIMAL(19,0) NOT NULL,
  `transaction_count` BIGINT NOT NULL DEFAULT 0,
  `cancel_amount` DECIMAL(19,0) NOT NULL,
  `cancel_count` BIGINT NOT NULL,
  `net_sales` DECIMAL(19,0) NOT NULL,
  `merchant_paid_amount` DECIMAL(19,0) NOT NULL,
  `platform_fee_amount` DECIMAL(19,0) NULL,
  `outstanding_amount` DECIMAL(19,0) NULL,
  `settlement_count` BIGINT NOT NULL,
  `delayed_count` BIGINT NULL,
  `exception_count` BIGINT NULL,
  `loaded_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`analytics_daily_id`),
  UNIQUE KEY `uk_analytics_merchant_daily_01` (platform_id,merchant_id,stat_date)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_analytics_db`.`analytics_enterprise_report` (
  `report_id` BIGINT NOT NULL AUTO_INCREMENT,
  `merchant_id` VARCHAR(64) NOT NULL,
  `platform_id` VARCHAR(64) NOT NULL,
  `analysis_start_date` DATE NOT NULL,
  `analysis_end_date` DATE NOT NULL,
  `metrics_snapshot` JSON NOT NULL,
  `growth_analysis` TEXT NULL,
  `cashflow_analysis` TEXT NULL,
  `seasonality_analysis` TEXT NULL,
  `risk_analysis` TEXT NULL,
  `financial_insight` TEXT NULL,
  `model_version` VARCHAR(128) NOT NULL,
  `prompt_version` VARCHAR(64) NOT NULL,
  `data_as_of` DATETIME(3) NOT NULL,
  `generated_at` DATETIME(3) NOT NULL,
  `generation_key` CHAR(64) NOT NULL,
  PRIMARY KEY (`report_id`),
  UNIQUE KEY `uk_analytics_enterprise_report_01` (generation_key),
  KEY `idx_analytics_enterprise_report_01` (platform_id,merchant_id,generated_at),
  CONSTRAINT `chk_analytics_enterprise_report_01` CHECK (analysis_end_date>=analysis_start_date)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 03-interface-tables.sql
CREATE TABLE `bank_interface_db`.`interface_platform` (
  `platform_id` BIGINT NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `pg_merchant_id` VARCHAR(64) NOT NULL,
  `fund_account_id` BIGINT NULL,
  `payout_delay_days` INT UNSIGNED NULL COMMENT '기존 일정 보관용. 현재 정산 일정 계산에 미사용',
  `payout_time` TIME NULL COMMENT '기존 지급 시각 보관용(KST). 현재 계산에 미사용',
  `holiday_dates` JSON NULL COMMENT '기존 제외 날짜 보관용. 현재 계산에 미사용',
  `policy_version` INT UNSIGNED NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `updated_at` DATETIME(3) NOT NULL,
  `payout_day_unit` VARCHAR(16) NULL COMMENT '기존 일정 구분 보관용. 현재 계산은 계약 settlement_cycle 사용',
  `weekly_terms` JSON NULL COMMENT '기존 주간 일정 보관용. 현재 계산에 미사용',
  PRIMARY KEY (`platform_id`),
  UNIQUE KEY `uk_interface_platform_01` (pg_id,pg_merchant_id),
  UNIQUE KEY `uk_interface_platform_02` (fund_account_id),
  CONSTRAINT `chk_interface_platform_01` CHECK (status IN ('DRAFT','ACTIVE','SUSPENDED')),
  CONSTRAINT `chk_interface_platform_02` CHECK (payout_day_unit IS NULL OR payout_day_unit IN ('CALENDAR_DAY','BUSINESS_DAY','WEEKLY')),
  CONSTRAINT `chk_interface_platform_03` CHECK (status<>'ACTIVE' OR fund_account_id IS NOT NULL),
  CONSTRAINT `chk_interface_platform_04` CHECK (payout_delay_days IS NULL OR payout_delay_days BETWEEN 1 AND 365)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_interface_db`.`interface_message` (
  `message_id` BIGINT NOT NULL AUTO_INCREMENT,
  `direction` VARCHAR(3) NOT NULL,
  `peer_type` VARCHAR(16) NOT NULL,
  `peer_id` VARCHAR(64) NOT NULL,
  `message_type` VARCHAR(32) NOT NULL,
  `external_id` VARCHAR(100) NOT NULL,
  `payload` JSON NOT NULL,
  `payload_hash` CHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `attempt_count` INT UNSIGNED NOT NULL DEFAULT 0,
  `last_error` VARCHAR(500) NULL,
  `created_at` DATETIME(3) NOT NULL,
  `processed_at` DATETIME(3) NULL,
  PRIMARY KEY (`message_id`),
  UNIQUE KEY `uk_interface_message_01` (direction,peer_type,peer_id,message_type,external_id),
  KEY `idx_interface_message_01` (status,created_at),
  CONSTRAINT `chk_interface_message_01` CHECK (direction IN ('IN','OUT')),
  CONSTRAINT `chk_interface_message_02` CHECK (peer_type IN ('PG','PLATFORM'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_interface_db`.`interface_platform_order` (
  `order_record_id` BIGINT NOT NULL AUTO_INCREMENT,
  `source_message_id` BIGINT NOT NULL,
  `platform_id` VARCHAR(64) NOT NULL,
  `order_id` VARCHAR(64) NOT NULL,
  `merchant_id` VARCHAR(64) NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `pg_payment_id` VARCHAR(100) NULL,
  `order_amount_krw` DECIMAL(19,0) NOT NULL,
  `canceled_amount_krw` DECIMAL(19,0) NOT NULL,
  `currency` CHAR(3) NOT NULL,
  `order_status` VARCHAR(16) NOT NULL,
  `service_completed_at` DATETIME(3) NULL,
  `account_snapshot` JSON NOT NULL,
  `source_revision` INT UNSIGNED NOT NULL,
  `completion_event` VARCHAR(32) NULL,
  `hold_status` VARCHAR(16) NOT NULL DEFAULT 'CLEAR',
  `ordered_at` DATETIME(3) NOT NULL,
  `cancel_status` VARCHAR(24) NOT NULL DEFAULT 'NONE',
  PRIMARY KEY (`order_record_id`),
  UNIQUE KEY `uk_interface_platform_order_01` (platform_id,order_id),
  CONSTRAINT `chk_interface_platform_order_01` CHECK (hold_status IN ('CLEAR','HELD')),
  CONSTRAINT `chk_interface_platform_order_02` CHECK (order_amount_krw>0),
  CONSTRAINT `chk_interface_platform_order_03` CHECK (canceled_amount_krw IN (0,order_amount_krw)),
  CONSTRAINT `chk_interface_platform_order_04` CHECK (source_revision>=1),
  CONSTRAINT `chk_interface_platform_order_05` CHECK (cancel_status IN ('NONE','REQUESTED','CONFIRMED','REJECTED')),
  CONSTRAINT `chk_interface_platform_order_06` CHECK (order_status IN ('PAID','COMPLETED','CANCELED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_interface_db`.`interface_pg_payment` (
  `payment_record_id` BIGINT NOT NULL AUTO_INCREMENT,
  `source_message_id` BIGINT NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `payment_id` VARCHAR(100) NOT NULL,
  `platform_id` VARCHAR(64) NOT NULL,
  `merchant_id` VARCHAR(64) NULL,
  `order_id` VARCHAR(64) NOT NULL,
  `pg_merchant_id` VARCHAR(64) NOT NULL,
  `amount_krw` DECIMAL(19,0) NOT NULL,
  `cancel_amount_krw` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `pg_fee_krw` DECIMAL(19,0) NOT NULL,
  `currency` CHAR(3) NOT NULL,
  `payment_status` VARCHAR(20) NOT NULL,
  `approved_at` DATETIME(3) NOT NULL,
  `canceled_at` DATETIME(3) NULL,
  `source_revision` INT UNSIGNED NOT NULL,
  `deposit_id` BIGINT NULL,
  `allocated_amount` DECIMAL(19,0) NULL,
  PRIMARY KEY (`payment_record_id`),
  UNIQUE KEY `uk_interface_pg_payment_01` (pg_id,payment_id),
  KEY `idx_interface_pg_payment_01` (platform_id,order_id),
  CONSTRAINT `chk_interface_pg_payment_01` CHECK (amount_krw>0),
  CONSTRAINT `chk_interface_pg_payment_02` CHECK (cancel_amount_krw IN (0,amount_krw)),
  CONSTRAINT `chk_interface_pg_payment_03` CHECK ((deposit_id IS NULL AND allocated_amount IS NULL) OR (deposit_id IS NOT NULL AND allocated_amount IS NOT NULL AND allocated_amount=amount_krw)),
  CONSTRAINT `chk_interface_pg_payment_04` CHECK (source_revision>=1),
  CONSTRAINT `chk_interface_pg_payment_05` CHECK (payment_status IN ('APPROVED','CANCELED')),
  CONSTRAINT `chk_interface_pg_payment_06` CHECK ((payment_status='APPROVED' AND cancel_amount_krw=0 AND canceled_at IS NULL) OR (payment_status='CANCELED' AND cancel_amount_krw=amount_krw AND canceled_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_interface_db`.`interface_pg_batch` (
  `batch_record_id` BIGINT NOT NULL AUTO_INCREMENT,
  `message_id` BIGINT NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `batch_id` VARCHAR(100) NOT NULL,
  `platform_code` VARCHAR(64) NOT NULL,
  `mid` VARCHAR(64) NOT NULL,
  `account_ref` VARCHAR(64) NOT NULL,
  `currency` CHAR(3) NOT NULL,
  `declared_count` INT UNSIGNED NOT NULL,
  `declared_amount` DECIMAL(19,0) NOT NULL,
  PRIMARY KEY (`batch_record_id`),
  UNIQUE KEY `uk_interface_pg_batch_01` (pg_id,batch_id),
  UNIQUE KEY `uk_interface_pg_batch_02` (message_id),
  CONSTRAINT `chk_interface_pg_batch_01` CHECK (declared_count>0 AND declared_amount>0)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_interface_db`.`interface_pg_batch_item` (
  `batch_item_id` BIGINT NOT NULL AUTO_INCREMENT,
  `batch_record_id` BIGINT NOT NULL,
  `payment_id` VARCHAR(100) NOT NULL,
  `statement_amount` DECIMAL(19,0) NOT NULL,
  `statement_fee` DECIMAL(19,0) NOT NULL,
  PRIMARY KEY (`batch_item_id`),
  UNIQUE KEY `uk_interface_pg_batch_item_01` (batch_record_id,payment_id),
  CONSTRAINT `chk_interface_pg_batch_item_01` CHECK (statement_amount>0)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_interface_db`.`interface_import_checkpoint` (
  `stream_type` VARCHAR(32) NOT NULL,
  `last_source_id` BIGINT NOT NULL,
  `updated_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`stream_type`),
  CONSTRAINT `chk_interface_import_checkpoint_01` CHECK (stream_type IN ('PLATFORM_ORDER','PG_PAYMENT') AND last_source_id >= 0)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 04-core-tables.sql
CREATE TABLE `bank_core_db`.`core_account` (
  `account_id` BIGINT NOT NULL AUTO_INCREMENT,
  `owner_type` VARCHAR(20) NOT NULL,
  `owner_ref` VARCHAR(64) NOT NULL,
  `account_number` VARBINARY(512) NOT NULL,
  `account_number_hmac` BINARY(32) NOT NULL,
  `balance` DECIMAL(19,0) NOT NULL,
  `held_balance` DECIMAL(19,0) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `updated_at` DATETIME(3) NOT NULL,
  `holder_name` VARCHAR(100) NOT NULL,
  PRIMARY KEY (`account_id`),
  UNIQUE KEY `uk_core_account_01` (account_number_hmac),
  CONSTRAINT `chk_core_account_01` CHECK (held_balance>=0 AND (owner_type='EXTERNAL_CLEARING' OR balance>=held_balance)),
  CONSTRAINT `chk_core_account_02` CHECK (status IN ('ACTIVE','FROZEN','CLOSED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_core_db`.`core_deposit` (
  `deposit_id` BIGINT NOT NULL AUTO_INCREMENT,
  `external_deposit_id` VARCHAR(100) NOT NULL,
  `pg_id` VARCHAR(64) NOT NULL,
  `account_id` BIGINT NOT NULL,
  `counter_account_id` BIGINT NOT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `payload_hash` CHAR(64) NOT NULL,
  `deposit_status` VARCHAR(16) NOT NULL,
  `reserved_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `paid_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `returned_amount` DECIMAL(19,0) NOT NULL DEFAULT 0,
  `deposited_at` DATETIME(3) NULL,
  `bank_transaction_ref` VARCHAR(100) NOT NULL,
  `manifest_message_id` BIGINT NULL,
  `reconciliation_status` VARCHAR(16) NOT NULL,
  PRIMARY KEY (`deposit_id`),
  UNIQUE KEY `uk_core_deposit_01` (bank_transaction_ref),
  KEY `idx_core_deposit_01` (pg_id,external_deposit_id),
  CONSTRAINT `chk_core_deposit_01` CHECK (amount>0 AND reserved_amount>=0 AND paid_amount>=0 AND returned_amount>=0 AND reserved_amount+paid_amount+returned_amount<=amount),
  CONSTRAINT `chk_core_deposit_02` CHECK (account_id<>counter_account_id),
  CONSTRAINT `chk_core_deposit_03` CHECK (deposit_status<>'SUCCEEDED' OR deposited_at IS NOT NULL),
  CONSTRAINT `chk_core_deposit_04` CHECK (deposit_status IN ('PENDING','SUCCEEDED','FAILED')),
  CONSTRAINT `chk_core_deposit_05` CHECK (reconciliation_status IN ('PENDING','MATCHED','MISMATCH')),
  CONSTRAINT `chk_core_deposit_06` CHECK (reconciliation_status<>'MATCHED' OR deposit_status='SUCCEEDED')
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_core_db`.`core_transfer` (
  `payout_id` BIGINT NOT NULL,
  `deposit_id` BIGINT NOT NULL,
  `from_account_id` BIGINT NOT NULL,
  `to_account_id` BIGINT NOT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `payload_hash` CHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `attempt_count` INT UNSIGNED NOT NULL DEFAULT 0,
  `failure_reason` VARCHAR(500) NULL,
  `requested_at` DATETIME(3) NOT NULL,
  `completed_at` DATETIME(3) NULL,
  PRIMARY KEY (`payout_id`),
  CONSTRAINT `chk_core_transfer_01` CHECK (amount>0 AND from_account_id<>to_account_id),
  CONSTRAINT `chk_core_transfer_02` CHECK (status<>'SUCCEEDED' OR completed_at IS NOT NULL),
  CONSTRAINT `chk_core_transfer_03` CHECK (status IN ('PENDING','SUCCEEDED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_core_db`.`core_refund` (
  `refund_id` BIGINT NOT NULL,
  `deposit_id` BIGINT NOT NULL,
  `from_account_id` BIGINT NOT NULL,
  `to_account_id` BIGINT NOT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `payload_hash` CHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `attempt_count` INT UNSIGNED NOT NULL DEFAULT 0,
  `failure_reason` VARCHAR(500) NULL,
  `requested_at` DATETIME(3) NOT NULL,
  `completed_at` DATETIME(3) NULL,
  `payment_record_id` BIGINT NOT NULL,
  PRIMARY KEY (`refund_id`),
  UNIQUE KEY `uk_core_refund_01` (payment_record_id),
  CONSTRAINT `chk_core_refund_01` CHECK (amount>0 AND from_account_id<>to_account_id),
  CONSTRAINT `chk_core_refund_02` CHECK (status<>'SUCCEEDED' OR completed_at IS NOT NULL),
  CONSTRAINT `chk_core_refund_03` CHECK (status IN ('PENDING','SUCCEEDED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE `bank_core_db`.`core_ledger_entry` (
  `entry_id` BIGINT NOT NULL AUTO_INCREMENT,
  `deposit_id` BIGINT NULL,
  `transfer_payout_id` BIGINT NULL,
  `refund_id` BIGINT NULL,
  `account_id` BIGINT NOT NULL,
  `entry_side` VARCHAR(8) NOT NULL,
  `amount` DECIMAL(19,0) NOT NULL,
  `balance_after` DECIMAL(19,0) NOT NULL,
  `occurred_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`entry_id`),
  UNIQUE KEY `uk_core_ledger_entry_01` (deposit_id,entry_side),
  UNIQUE KEY `uk_core_ledger_entry_02` (transfer_payout_id,entry_side),
  UNIQUE KEY `uk_core_ledger_entry_03` (refund_id,entry_side),
  CONSTRAINT `chk_core_ledger_entry_01` CHECK ((deposit_id IS NOT NULL)+(transfer_payout_id IS NOT NULL)+(refund_id IS NOT NULL)=1),
  CONSTRAINT `chk_core_ledger_entry_02` CHECK (amount>0),
  CONSTRAINT `chk_core_ledger_entry_03` CHECK (entry_side IN ('DEBIT','CREDIT'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 담당자: 최종관 / 날짜: 2026-12-01
-- 계정계 요청 키와 거래 ID를 연결해 재전송된 요청이 여러 번 반영되는 일을 막는다.
-- 지급·반환의 재시도 해시가 비어 있으면 최초 실행 요청이다.
-- 지급 결과를 요청자와 지급 지시 ID로 조회할 수 있도록 복합 인덱스를 함께 만든다.
CREATE TABLE bank_core_db.core_deposit_request (
    actor_hash CHAR(64) NOT NULL,
    key_hash CHAR(64) NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    deposit_id BIGINT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (actor_hash, key_hash),
    CONSTRAINT fk_core_deposit_request_deposit FOREIGN KEY (deposit_id)
        REFERENCES bank_core_db.core_deposit(deposit_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE bank_core_db.core_transfer_request (
    actor_hash CHAR(64) NOT NULL,
    key_hash CHAR(64) NOT NULL,
    payout_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    retry_payload_hash CHAR(64) NULL,
    PRIMARY KEY (actor_hash, key_hash),
    KEY idx_core_transfer_request_actor_payout (actor_hash, payout_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE bank_core_db.core_refund_request (
    actor_hash CHAR(64) NOT NULL,
    key_hash CHAR(64) NOT NULL,
    refund_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    retry_payload_hash CHAR(64) NULL,
    PRIMARY KEY (actor_hash, key_hash),
    KEY idx_core_refund_request_actor_refund (actor_hash, refund_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 05-foreign-keys.sql
ALTER TABLE `bank_settlement_db`.`settlement_request`
  ADD CONSTRAINT `fk_settlement_request_ec800bc4` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`trade_reconciliations`
  ADD CONSTRAINT `fk_trade_reconciliations_4b497656` FOREIGN KEY (`platform_order_id`)
  REFERENCES `bank_interface_db`.`interface_platform_order` (`order_record_id`);

ALTER TABLE `bank_settlement_db`.`trade_reconciliations`
  ADD CONSTRAINT `fk_trade_reconciliations_b016dfb4` FOREIGN KEY (`pg_payment_id`)
  REFERENCES `bank_interface_db`.`interface_pg_payment` (`payment_record_id`);

ALTER TABLE `bank_settlement_db`.`seller_settlement_items`
  ADD CONSTRAINT `fk_seller_settlement_items_84c11ca8` FOREIGN KEY (`trade_reconciliation_id`)
  REFERENCES `bank_settlement_db`.`trade_reconciliations` (`trade_reconciliation_id`);

ALTER TABLE `bank_settlement_db`.`seller_settlement_items`
  ADD CONSTRAINT `fk_seller_settlement_items_d47cb22f` FOREIGN KEY (`contract_id`)
  REFERENCES `bank_settlement_db`.`platform_merchant_contract` (`contract_id`);

ALTER TABLE `bank_settlement_db`.`seller_settlement_items`
  ADD CONSTRAINT `fk_seller_settlement_items_e9fe218d` FOREIGN KEY (`request_id`)
  REFERENCES `bank_settlement_db`.`settlement_request` (`request_id`);

ALTER TABLE `bank_settlement_db`.`seller_settlement_items`
  ADD CONSTRAINT `fk_seller_settlement_items_ca4ff41a` FOREIGN KEY (`merchant_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`merchant_id`);

ALTER TABLE `bank_settlement_db`.`pg_settlement_reconciliations`
  ADD CONSTRAINT `fk_pg_settlement_reconciliations_2cbfb9ad` FOREIGN KEY (`batch_item_id`)
  REFERENCES `bank_interface_db`.`interface_pg_batch_item` (`batch_item_id`);

ALTER TABLE `bank_settlement_db`.`pg_settlement_reconciliations`
  ADD CONSTRAINT `fk_pg_settlement_reconciliations_46252421` FOREIGN KEY (`payment_record_id`)
  REFERENCES `bank_interface_db`.`interface_pg_payment` (`payment_record_id`);

ALTER TABLE `bank_settlement_db`.`pg_deposit_reconciliations`
  ADD CONSTRAINT `fk_pg_deposit_reconciliations_5a2de899` FOREIGN KEY (`batch_record_id`)
  REFERENCES `bank_interface_db`.`interface_pg_batch` (`batch_record_id`);

ALTER TABLE `bank_settlement_db`.`pg_deposit_reconciliations`
  ADD CONSTRAINT `fk_pg_deposit_reconciliations_7f2f7eb6` FOREIGN KEY (`deposit_id`)
  REFERENCES `bank_core_db`.`core_deposit` (`deposit_id`);

ALTER TABLE `bank_settlement_db`.`payout_checks`
  ADD CONSTRAINT `fk_payout_checks_ec800bc4` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`payout_checks`
  ADD CONSTRAINT `fk_payout_checks_b251ba9f` FOREIGN KEY (`seller_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`merchant_id`);

ALTER TABLE `bank_settlement_db`.`payout_checks`
  ADD CONSTRAINT `fk_payout_checks_d3f146b4` FOREIGN KEY (`seller_settlement_item_id`)
  REFERENCES `bank_settlement_db`.`seller_settlement_items` (`seller_settlement_item_id`);

ALTER TABLE `bank_settlement_db`.`payout_checks`
  ADD CONSTRAINT `fk_payout_checks_cb0d020b` FOREIGN KEY (`platform_id`, `seller_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`platform_id`, `merchant_id`);

ALTER TABLE `bank_settlement_db`.`settlement_payout_instruction`
  ADD CONSTRAINT `fk_settlement_payout_instruction_d3f146b4` FOREIGN KEY (`seller_settlement_item_id`)
  REFERENCES `bank_settlement_db`.`seller_settlement_items` (`seller_settlement_item_id`);

ALTER TABLE `bank_settlement_db`.`settlement_payout_instruction`
  ADD CONSTRAINT `fk_settlement_payout_instruction_7f2f7eb6` FOREIGN KEY (`deposit_id`)
  REFERENCES `bank_core_db`.`core_deposit` (`deposit_id`);

ALTER TABLE `bank_settlement_db`.`settlement_payout_instruction`
  ADD CONSTRAINT `fk_settlement_payout_instruction_3283e6e3` FOREIGN KEY (`settlement_account_id`)
  REFERENCES `bank_settlement_db`.`settlement_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`settlement_payout_instruction`
  ADD CONSTRAINT `fk_settlement_payout_instruction_9116d44c` FOREIGN KEY (`from_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`settlement_payout_instruction`
  ADD CONSTRAINT `fk_settlement_payout_instruction_7d73d3a1` FOREIGN KEY (`to_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`settlement_refund`
  ADD CONSTRAINT `fk_settlement_refund_46252421` FOREIGN KEY (`payment_record_id`)
  REFERENCES `bank_interface_db`.`interface_pg_payment` (`payment_record_id`);

ALTER TABLE `bank_settlement_db`.`settlement_refund`
  ADD CONSTRAINT `fk_settlement_refund_6dd4b6a3` FOREIGN KEY (`order_record_id`)
  REFERENCES `bank_interface_db`.`interface_platform_order` (`order_record_id`);

ALTER TABLE `bank_settlement_db`.`settlement_refund`
  ADD CONSTRAINT `fk_settlement_refund_7b2f3408` FOREIGN KEY (`platform_message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_settlement_db`.`settlement_refund`
  ADD CONSTRAINT `fk_settlement_refund_ca43b61b` FOREIGN KEY (`pg_message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_settlement_db`.`settlement_refund`
  ADD CONSTRAINT `fk_settlement_refund_fb105b66` FOREIGN KEY (`pg_result_message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_settlement_db`.`settlement_event`
  ADD CONSTRAINT `fk_settlement_event_086d1c78` FOREIGN KEY (`actor_id`)
  REFERENCES `bank_settlement_db`.`user_account` (`user_id`);

ALTER TABLE `bank_settlement_db`.`platform`
  ADD CONSTRAINT `fk_platform_7137144e` FOREIGN KEY (`industry_id`)
  REFERENCES `bank_settlement_db`.`industry` (`industry_id`);

ALTER TABLE `bank_settlement_db`.`platform`
  ADD CONSTRAINT `fk_platform_3283e6e3` FOREIGN KEY (`settlement_account_id`)
  REFERENCES `bank_settlement_db`.`settlement_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`industry_template`
  ADD CONSTRAINT `fk_industry_template_industry` FOREIGN KEY (`industry_id`)
  REFERENCES `bank_settlement_db`.`industry` (`industry_id`);

ALTER TABLE `bank_settlement_db`.`industry_template`
  ADD CONSTRAINT `fk_industry_template_approved_by` FOREIGN KEY (`approved_by`)
  REFERENCES `bank_settlement_db`.`user_account` (`user_id`);

ALTER TABLE `bank_settlement_db`.`platform_template`
  ADD CONSTRAINT `fk_platform_template_platform` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`platform_template`
  ADD CONSTRAINT `fk_platform_template_industry_template` FOREIGN KEY (`industry_template_id`)
  REFERENCES `bank_settlement_db`.`industry_template` (`template_id`);

ALTER TABLE `bank_settlement_db`.`platform_template`
  ADD CONSTRAINT `fk_platform_template_approved_by` FOREIGN KEY (`approved_by`)
  REFERENCES `bank_settlement_db`.`user_account` (`user_id`);

ALTER TABLE `bank_settlement_db`.`merchant`
  ADD CONSTRAINT `fk_merchant_ec800bc4` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`merchant`
  ADD CONSTRAINT `fk_merchant_3283e6e3` FOREIGN KEY (`settlement_account_id`)
  REFERENCES `bank_settlement_db`.`settlement_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`settlement_account`
  ADD CONSTRAINT `fk_settlement_account_ec800bc4` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`settlement_account`
  ADD CONSTRAINT `fk_settlement_account_ca4ff41a` FOREIGN KEY (`merchant_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`merchant_id`);

ALTER TABLE `bank_settlement_db`.`settlement_account`
  ADD CONSTRAINT `fk_settlement_account_73c04576` FOREIGN KEY (`core_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`platform_merchant_contract`
  ADD CONSTRAINT `fk_platform_merchant_contract_ec800bc4` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`platform_merchant_contract`
  ADD CONSTRAINT `fk_platform_merchant_contract_platform_template` FOREIGN KEY (`platform_id`, `platform_template_id`)
  REFERENCES `bank_settlement_db`.`platform_template` (`platform_id`, `platform_template_id`);

ALTER TABLE `bank_settlement_db`.`platform_merchant_contract`
  ADD CONSTRAINT `fk_platform_merchant_contract_4788a9f7` FOREIGN KEY (`reviewed_by`)
  REFERENCES `bank_settlement_db`.`user_account` (`user_id`);

ALTER TABLE `bank_settlement_db`.`platform_merchant_contract`
  ADD CONSTRAINT `fk_platform_merchant_contract_ca4ff41a` FOREIGN KEY (`merchant_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`merchant_id`);

ALTER TABLE `bank_settlement_db`.`platform_merchant_contract`
  ADD CONSTRAINT `fk_platform_merchant_contract_c2771c7c` FOREIGN KEY (`platform_id`, `merchant_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`platform_id`, `merchant_id`);

ALTER TABLE `bank_analytics_db`.`analytics_settlement`
  ADD CONSTRAINT `fk_analytics_settlement_0fd05a83` FOREIGN KEY (`payment_record_id`)
  REFERENCES `bank_analytics_db`.`analytics_payment` (`payment_record_id`);

ALTER TABLE `bank_interface_db`.`interface_platform`
  ADD CONSTRAINT `fk_interface_platform_ec800bc4` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_interface_db`.`interface_platform`
  ADD CONSTRAINT `fk_interface_platform_fce4a766` FOREIGN KEY (`fund_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_interface_db`.`interface_platform_order`
  ADD CONSTRAINT `fk_interface_platform_order_c68481c9` FOREIGN KEY (`source_message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_interface_db`.`interface_pg_payment`
  ADD CONSTRAINT `fk_interface_pg_payment_c68481c9` FOREIGN KEY (`source_message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_interface_db`.`interface_pg_payment`
  ADD CONSTRAINT `fk_interface_pg_payment_7f2f7eb6` FOREIGN KEY (`deposit_id`)
  REFERENCES `bank_core_db`.`core_deposit` (`deposit_id`);

ALTER TABLE `bank_interface_db`.`interface_pg_batch`
  ADD CONSTRAINT `fk_interface_pg_batch_f5a918c7` FOREIGN KEY (`message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_interface_db`.`interface_pg_batch_item`
  ADD CONSTRAINT `fk_interface_pg_batch_item_5a2de899` FOREIGN KEY (`batch_record_id`)
  REFERENCES `bank_interface_db`.`interface_pg_batch` (`batch_record_id`);

ALTER TABLE `bank_core_db`.`core_deposit`
  ADD CONSTRAINT `fk_core_deposit_0032efa3` FOREIGN KEY (`account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_core_db`.`core_deposit`
  ADD CONSTRAINT `fk_core_deposit_c98271d7` FOREIGN KEY (`counter_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_core_db`.`core_deposit`
  ADD CONSTRAINT `fk_core_deposit_fbad82e3` FOREIGN KEY (`manifest_message_id`)
  REFERENCES `bank_interface_db`.`interface_message` (`message_id`);

ALTER TABLE `bank_core_db`.`core_transfer`
  ADD CONSTRAINT `fk_core_transfer_3c951640` FOREIGN KEY (`payout_id`)
  REFERENCES `bank_settlement_db`.`settlement_payout_instruction` (`payout_id`);

ALTER TABLE `bank_core_db`.`core_transfer`
  ADD CONSTRAINT `fk_core_transfer_7f2f7eb6` FOREIGN KEY (`deposit_id`)
  REFERENCES `bank_core_db`.`core_deposit` (`deposit_id`);

ALTER TABLE `bank_core_db`.`core_transfer`
  ADD CONSTRAINT `fk_core_transfer_9116d44c` FOREIGN KEY (`from_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_core_db`.`core_transfer`
  ADD CONSTRAINT `fk_core_transfer_7d73d3a1` FOREIGN KEY (`to_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_core_db`.`core_refund`
  ADD CONSTRAINT `fk_core_refund_9694dc33` FOREIGN KEY (`refund_id`)
  REFERENCES `bank_settlement_db`.`settlement_refund` (`refund_id`);

ALTER TABLE `bank_core_db`.`core_refund`
  ADD CONSTRAINT `fk_core_refund_7f2f7eb6` FOREIGN KEY (`deposit_id`)
  REFERENCES `bank_core_db`.`core_deposit` (`deposit_id`);

ALTER TABLE `bank_core_db`.`core_refund`
  ADD CONSTRAINT `fk_core_refund_9116d44c` FOREIGN KEY (`from_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_core_db`.`core_refund`
  ADD CONSTRAINT `fk_core_refund_7d73d3a1` FOREIGN KEY (`to_account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_core_db`.`core_refund`
  ADD CONSTRAINT `fk_core_refund_46252421` FOREIGN KEY (`payment_record_id`)
  REFERENCES `bank_interface_db`.`interface_pg_payment` (`payment_record_id`);

ALTER TABLE `bank_core_db`.`core_ledger_entry`
  ADD CONSTRAINT `fk_core_ledger_entry_7f2f7eb6` FOREIGN KEY (`deposit_id`)
  REFERENCES `bank_core_db`.`core_deposit` (`deposit_id`);

ALTER TABLE `bank_core_db`.`core_ledger_entry`
  ADD CONSTRAINT `fk_core_ledger_entry_d669f0ca` FOREIGN KEY (`transfer_payout_id`)
  REFERENCES `bank_core_db`.`core_transfer` (`payout_id`);

ALTER TABLE `bank_core_db`.`core_ledger_entry`
  ADD CONSTRAINT `fk_core_ledger_entry_0c700ef3` FOREIGN KEY (`refund_id`)
  REFERENCES `bank_core_db`.`core_refund` (`refund_id`);

ALTER TABLE `bank_core_db`.`core_ledger_entry`
  ADD CONSTRAINT `fk_core_ledger_entry_0032efa3` FOREIGN KEY (`account_id`)
  REFERENCES `bank_core_db`.`core_account` (`account_id`);

ALTER TABLE `bank_settlement_db`.`user_account`
  ADD CONSTRAINT `fk_user_account_platform` FOREIGN KEY (`platform_id`)
  REFERENCES `bank_settlement_db`.`platform` (`platform_id`);

ALTER TABLE `bank_settlement_db`.`user_account`
  ADD CONSTRAINT `fk_user_account_merchant` FOREIGN KEY (`merchant_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`merchant_id`);

