-- 은행 DB 초기화: 스키마·기본 데이터·법령·정산 정책·플랫폼 등록.
-- 신규 빈 개발 DB 전용. 기존 DB에 재실행하지 않는다.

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

-- 담당자: 최종관 / 날짜: 2026-12-05
-- 기능: 업종 템플릿 삭제를 행 삭제 대신 DELETED 상태 변경으로 남기도록 상태 값에 DELETED를 추가합니다.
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
  CONSTRAINT `chk_industry_template_01` CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','DELETED')),
  CONSTRAINT `chk_industry_template_02` CHECK (status <> 'APPROVED' OR (approved_by IS NOT NULL AND approved_at IS NOT NULL)),
  CONSTRAINT `chk_industry_template_03` CHECK (status <> 'REJECTED' OR rejection_reason IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 담당자: 최종관 / 날짜: 2026-12-05
-- 기능: 은행 담당자 역할을 플랫폼 등록(BANK_REGISTRAR), 승인(BANK_APPROVER), 정산(BANK_OPERATOR)으로 나누고, 모든 권한을 가진 SUPER_ADMIN을 둡니다.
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
  CONSTRAINT `chk_user_account_02` CHECK (role IN ('BANK_REGISTRAR','BANK_APPROVER','BANK_OPERATOR','PLATFORM','MERCHANT','SUPER_ADMIN')),
  CONSTRAINT `chk_user_account_03` CHECK ((role IN ('BANK_REGISTRAR','BANK_APPROVER','BANK_OPERATOR') AND platform_id IS NULL AND merchant_id IS NULL) OR (role='PLATFORM' AND platform_id IS NOT NULL AND merchant_id IS NULL) OR (role='MERCHANT' AND platform_id IS NULL AND merchant_id IS NOT NULL) OR (role='SUPER_ADMIN' AND platform_id IS NOT NULL AND merchant_id IS NOT NULL))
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

-- 담당자: 최종관 / 날짜: 2026-12-05
-- 기능: 플랫폼 템플릿 삭제를 행 삭제 대신 DELETED 상태 변경으로 남기도록 상태 값에 DELETED를 추가합니다.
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
  CONSTRAINT `chk_platform_template_01` CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','DELETED')),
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
  -- 최종관 2026-12-06: 7-2 전환 때 빠진 계약서 원문·항목 문구·AI 대조 결과 칸을 되살린다. 정산 계산에는 쓰지 않는다.
  `source_text` LONGTEXT NULL COMMENT '계약서 원문(개발용 합성 계약서). AI 대조 입력',
  `recipients_text` TEXT NULL COMMENT '제1조 수취 대상 수정 문구',
  `fee_policy_text` TEXT NULL COMMENT '제2조 수수료 수정 문구',
  `confirm_rule_text` TEXT NULL COMMENT '제3조 거래 확정 수정 문구',
  `settlement_cycle_text` TEXT NULL COMMENT '제4조 지급기한 수정 문구',
  `refund_policy_text` TEXT NULL COMMENT '제5조 취소·환불 수정 문구',
  `hold_policy_text` TEXT NULL COMMENT '제6조 지급보류 수정 문구',
  `comparison_result` JSON NULL COMMENT '계약서 원문과 플랫폼 정책의 AI 대조 결과',
  PRIMARY KEY (`contract_id`),
  UNIQUE KEY `uk_platform_merchant_contract_01` (platform_id,merchant_id,contract_version),
  KEY `idx_platform_merchant_contract_01` (platform_id,merchant_id,status),
  CONSTRAINT `chk_platform_merchant_contract_02` CHECK (fee_bps<=10000),
  CONSTRAINT `chk_platform_merchant_contract_03` CHECK (status <> 'APPROVED' OR (reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL AND fee_bps IS NOT NULL AND recipients IS NOT NULL AND confirm_rule IS NOT NULL AND settlement_cycle IS NOT NULL AND custom_fields IS NOT NULL)),
  CONSTRAINT `chk_platform_merchant_contract_04` CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','RETIRED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 담당자: 최종관 / 날짜: 2026-12-06
-- 기능: 입점자·플랫폼이 은행 정산 담당에게 남기는 정산 문의(금액·지연·이의제기·계좌·자료 보완·기타)와 처리 상태·답변을 저장합니다.
-- 입점자 문의는 merchant_id가 필수이고, 플랫폼 문의는 merchant_id 없이 남길 수 있습니다.
CREATE TABLE `bank_settlement_db`.`settlement_inquiry` (
  `inquiry_id` BIGINT NOT NULL AUTO_INCREMENT,
  `requester_type` VARCHAR(16) NOT NULL DEFAULT 'MERCHANT',
  `platform_id` BIGINT NOT NULL,
  `merchant_id` BIGINT NULL,
  `seller_settlement_item_id` BIGINT NULL,
  `inquiry_type` VARCHAR(20) NOT NULL,
  `content` VARCHAR(2000) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
  `answer` VARCHAR(2000) NULL,
  `created_by` BIGINT NOT NULL,
  `created_at` DATETIME(3) NOT NULL,
  `answered_at` DATETIME(3) NULL,
  `updated_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`inquiry_id`),
  KEY `idx_settlement_inquiry_01` (merchant_id,created_at),
  KEY `idx_settlement_inquiry_02` (status,created_at),
  KEY `idx_settlement_inquiry_03` (platform_id,requester_type,created_at),
  CONSTRAINT `chk_settlement_inquiry_01` CHECK (inquiry_type IN ('AMOUNT','DELAY','DISPUTE','ACCOUNT','SUPPLEMENT','OTHER')),
  CONSTRAINT `chk_settlement_inquiry_02` CHECK (status IN ('RECEIVED','IN_REVIEW','ANSWERED','CLOSED')),
  CONSTRAINT `chk_settlement_inquiry_03` CHECK (status <> 'ANSWERED' OR answer IS NOT NULL),
  CONSTRAINT `chk_settlement_inquiry_04` CHECK (requester_type IN ('MERCHANT','PLATFORM')),
  CONSTRAINT `chk_settlement_inquiry_05` CHECK (requester_type = 'PLATFORM' OR merchant_id IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 담당자: 최종관 / 날짜: 2026-12-06
-- 기능: 도입 전 체험 화면에서 예비 플랫폼이 남긴 도입 신청(회사·담당자 연락처·체험한 승인 규칙·체험 요약)과 은행 등록 담당의 처리 상태를 저장합니다.
CREATE TABLE `bank_settlement_db`.`platform_onboarding_request` (
  `request_id` BIGINT NOT NULL AUTO_INCREMENT,
  `company_name` VARCHAR(100) NOT NULL,
  `contact_name` VARCHAR(50) NOT NULL,
  `contact_email` VARCHAR(254) NOT NULL,
  `contact_phone` VARCHAR(30) NULL,
  `industry_id` BIGINT NOT NULL,
  `template_id` BIGINT NOT NULL,
  `monthly_order_count` INT NULL,
  `message` VARCHAR(1000) NULL,
  `trial_summary` JSON NOT NULL COMMENT '체험 요약: source, weeks, orderCount, orderAmount, sellerAmount, platformFee',
  `status` VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
  `handled_by` BIGINT NULL,
  `created_at` DATETIME(3) NOT NULL,
  `updated_at` DATETIME(3) NOT NULL,
  PRIMARY KEY (`request_id`),
  KEY `idx_platform_onboarding_request_01` (status,created_at),
  CONSTRAINT `chk_platform_onboarding_request_01` CHECK (status IN ('RECEIVED','CONTACTED','CLOSED')),
  CONSTRAINT `chk_platform_onboarding_request_02` CHECK (monthly_order_count IS NULL OR monthly_order_count >= 0)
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

-- 담당자: 최종관 / 날짜: 2026-12-06
-- 기능: 정산 문의와 도입 신청이 입점사·정산 항목·작성자, 업종·승인 템플릿·처리 담당자를 가리키도록 외래키를 둡니다.
ALTER TABLE `bank_settlement_db`.`settlement_inquiry`
  ADD CONSTRAINT `fk_settlement_inquiry_01` FOREIGN KEY (`platform_id`, `merchant_id`)
  REFERENCES `bank_settlement_db`.`merchant` (`platform_id`, `merchant_id`);

ALTER TABLE `bank_settlement_db`.`settlement_inquiry`
  ADD CONSTRAINT `fk_settlement_inquiry_02` FOREIGN KEY (`seller_settlement_item_id`)
  REFERENCES `bank_settlement_db`.`seller_settlement_items` (`seller_settlement_item_id`);

ALTER TABLE `bank_settlement_db`.`settlement_inquiry`
  ADD CONSTRAINT `fk_settlement_inquiry_03` FOREIGN KEY (`created_by`)
  REFERENCES `bank_settlement_db`.`user_account` (`user_id`);

ALTER TABLE `bank_settlement_db`.`platform_onboarding_request`
  ADD CONSTRAINT `fk_platform_onboarding_request_01` FOREIGN KEY (`industry_id`)
  REFERENCES `bank_settlement_db`.`industry` (`industry_id`);

ALTER TABLE `bank_settlement_db`.`platform_onboarding_request`
  ADD CONSTRAINT `fk_platform_onboarding_request_02` FOREIGN KEY (`template_id`)
  REFERENCES `bank_settlement_db`.`industry_template` (`template_id`);

ALTER TABLE `bank_settlement_db`.`platform_onboarding_request`
  ADD CONSTRAINT `fk_platform_onboarding_request_03` FOREIGN KEY (`handled_by`)
  REFERENCES `bank_settlement_db`.`user_account` (`user_id`);



-- 개발용 가상 마스터 | 6개 업종·12개 플랫폼·36개 입점사 목록 유지.
-- 기본 정산 정책은 AIR/PHM 4개 플랫폼에 구성하고, 하단 확장 설정에서 6개 플랫폼을 추가한다.
-- 적재 순서: 02 마스터 → 04 기존 법령 → 05 템플릿 → 06 입점사별 계약.
-- 암호화 계좌·계좌 검색 해시·로그인 해시는 기존 값을 보존한다.
-- 대외계의 기존 일정 필드는 NULL이며 계약 settlement_cycle만 계산에 사용한다.
SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';
USE `bank_settlement_db`;
START TRANSACTION;
INSERT INTO `bank_settlement_db`.`industry` (`industry_id`, `industry_code`, `industry_name`, `is_active`) VALUES
(1, 'AIR', '항공', 1),
(2, 'PHM', '의약품', 1),
(3, 'ACC', '숙박', 1),
(4, 'PRF', '문화·공연', 1),
(5, 'TRV', '여행', 1),
(6, 'DLV', '배달', 1);
INSERT INTO `bank_core_db`.`core_account` (`account_id`, `owner_type`, `owner_ref`, `account_number`, `account_number_hmac`, `balance`, `held_balance`, `status`, `updated_at`, `holder_name`) VALUES
(1, 'FUND', '1001', UNHEX('F06DF03976BAB6B24E588ACBA50368F701130053FD19934C9D9FB031E8B2D686FC89B678856A860B16'), UNHEX('B831F502943EC9202D5D13FB155CA59ABE75FAB297CB1B1BAD51E43A4C145647'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리항공'),
(2, 'PLATFORM', '1001', UNHEX('8FC60DAE94E7D58B8E859C35652D32BBCE27CD6B98E2CE657FCE08AAA927C23DC625C1C10D3F5122BF293FA92E'), UNHEX('0D19491CC5C859535BB4BEAFF1EA68A9F834BCC542F17AB5E972E0F6DA0C5748'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리항공'),
(3, 'MERCHANT', '10001', UNHEX('6BC7B05E44F66BC85A5E71F9B691AD584F8CA9FCE19FD1F221675C84C0255C693D0B2EF16C48AA51D37DFA8B15A4'), UNHEX('E5E5E2C8F9ED9B3366D6A7FE89203EFB432621666944AF3C58FAC555B662AA2F'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리스카이항공'),
(4, 'MERCHANT', '10002', UNHEX('AAFAE9E4E99DAA79368C5BF76072E58048FE92D295EC9E0CD497051CC008A8FD517EE3967194A8C3E125A10AA716'), UNHEX('E273D02535BAB7F150EA0B7949DEA801BA96543912864BB8C94984D8164C4881'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리블루항공'),
(5, 'MERCHANT', '10003', UNHEX('7589A5E71871D40A49BCF34EA1DF0A94D7E1880F8AF006F68C98FD433EA6494C1C2FC528D12F692F874B43AD6802'), UNHEX('168AAB887DA75B282CAE7CDB3E299F04BB2040CC78F730DE26EF684C357136BF'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리윈드항공'),
(6, 'FUND', '1002', UNHEX('0B599F7C201FBDA42103425CB722FFDFD886BF034DCD62E1803424240659D18CD18068C1281CDD4F4D'), UNHEX('55DD52116A09EC977549DD0817D94AE508095FE6B685796DCD695FC90A77F085'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '하늘투어'),
(7, 'PLATFORM', '1002', UNHEX('195D948A4FEFEF7D603A3C4F8FEC09EB868D789D796961D72FC349CDCC1EA53FA2FD84714CEB0ED2984C1FB9D7'), UNHEX('9C7091587B69928565782BDE40F9169892BB7E6AA84CE6B03E43215928FFC787'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '하늘투어'),
(8, 'MERCHANT', '10004', UNHEX('E2700A13FB6171AFD6DFC41A192619717778312245A0117791DC99BEC2D037BD1AAEA322A07621D15F5334D6851F'), UNHEX('E439E165988F890E1200881AE86629A4D5DCCBFC3640280A0ADF11CF771AAA6D'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '하늘스타항공'),
(9, 'MERCHANT', '10005', UNHEX('9EAC5D20C8044489EF8F4890C682E8011D5981171753CEE9E8976ECD3F536028DD74918DE53AC99FD97FDE71C968'), UNHEX('AD75845F553D44D5B08AECEEC4C784D325B69675417D4DAA0F031140D5D4FEC1'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '하늘웨이항공'),
(10, 'MERCHANT', '10006', UNHEX('5DA62AF6755FB598E7D997219DF0BD6D9F7485C17A615C49C43C6AAE6BC6EFB84BED006E9B28DD4D92142BF1CEB0'), UNHEX('915535355E6F86360F6413F44D473109C1591376C77AB26327BE192FC3AE6B6E'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '하늘플라이항공'),
(11, 'FUND', '1003', UNHEX('A7E904711B9CC59AD6BC94A44C75744FCEC9CF807353281938AD281EB94ADDAB94B36CAFAC9B5645F2'), UNHEX('EA5371EC0240F8625BFFAD77615B052703A259868336F7F9BAB6D4EB393EE83C'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리메디'),
(12, 'PLATFORM', '1003', UNHEX('B53E1FA3D2399C1462A78934A7C707B3E90094A45E8700AEE26392FA96D75AA50E26ABA65C3C9554247530C76F'), UNHEX('C33B08E45F555FB5A762BE8941F9094FDD783E1014C9E09BF54E36829C48A7F9'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리메디'),
(13, 'MERCHANT', '10007', UNHEX('CD4FFE5112752B8C4BA525716404BD7E08ADA1C867282169AA1C5814365981732409DF230ABF9D0539AE49EAF1EB'), UNHEX('C779691A55E06D5CF06E22F74234551F32B94FE4A960230C064854925DE3878A'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리제약'),
(14, 'MERCHANT', '10008', UNHEX('A4F9AFD7F6FF3839B120A626E5C5AE7FC4642FC4D125E695A380BC789041528A8584FE2D87CEFDBF9EBB65B6C850'), UNHEX('2E159E3C05793C28F079B2CBE71A4E401D7E06D15C468EDE1FD5FF12807DEAD8'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리팜'),
(15, 'MERCHANT', '10009', UNHEX('3A740FDCB2169C3946D2E3168736F5D41AA57080C76F2A64923206EFD9578C66A099A34D93667E70D88B16C69F85'), UNHEX('3E793F5D05C977881BF0768D59947A7BEEF793C805C68435C68184E3F7C9D1ED'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리의약유통'),
(16, 'FUND', '1004', UNHEX('750374612B23978EAD46E85566669575A8E3F1327835ADD83C98F5EF451B0B66043FB80CE7C9AE5048'), UNHEX('D5D6C99E9450FB10E9E58ADAE7288F976039D3680D34CFD18B7EDE48950F4ED9'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '메디링크'),
(17, 'PLATFORM', '1004', UNHEX('765AB4B5BD8BE029E1B97E7E168253E76C190F4F5727B1F2A51CF121F9CBA3C9EF8EF917FD9BF4F07EC4C50DEF'), UNHEX('CFD80DE5C4487538F1B1E2052930356A82F63824313486B8B81616F8F9A319CB'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '메디링크'),
(18, 'MERCHANT', '10010', UNHEX('20DD0BDF371F70CB569967F1C8AD67BE4C52A12E985B1483C07D02C9AA008B8D697EF296A053EF27AF012548A3F5'), UNHEX('843FD33DA2DD0F6FC1F12A9AC12BFC46A0E51F09E640F42FCBFC0D9030AB2AEA'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '링크제약'),
(19, 'MERCHANT', '10011', UNHEX('AACD7A26D911733383832375849364E564D861E4661999F30E795F44A54196846DEE40A4D88618077A1DCFE8A21D'), UNHEX('67E5484260968141D26D9C1ECC49B230105371328151C30EA43ED6EC9B4E844C'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '링크팜'),
(20, 'MERCHANT', '10012', UNHEX('2AEA56241B49CF21B27E327BDE94D4730B17D4B64BD525815A5373628279E00DA0A9ACD3C58CFC20E843A98F14A0'), UNHEX('EC7F14F16D0F4DE9B29C9229EB80F3B11FABF21F2BF4313103D73452BF6E2F2C'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '링크의약유통'),
(21, 'FUND', '1005', UNHEX('96D9130284BD1632012EC54986B8DECAAD4DA4CA5824844F1FA3CC06CFA04CF3D7A5E085571BACF573'), UNHEX('284BE5CBB6A5B90322B4392D7B6C598098B594CE4CDFF9C7BCFD50C35D2028F1'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리스테이'),
(22, 'PLATFORM', '1005', UNHEX('CD7DF49E8AFF830AF5DF82FFDFDDB5FEE430C13DC5CFDB7ED783B8243F9305A7C47EC889580C960E73B42412E8'), UNHEX('8516ABED54950F1601C31118D50E9970731E34C14FD9C16D99C97263C789FD77'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리스테이'),
(23, 'MERCHANT', '10013', UNHEX('03D37FDEDDF579F9D2E693F40C5E170254C058896A70C9FBFCFD13DDDDD532242206AC158ADDFC3246B3F12029E1'), UNHEX('30FF2164ABD42A95FB9C4FAD35BA80B5C8704EA9B95F775154D698F445D2DB05'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리호텔'),
(24, 'MERCHANT', '10014', UNHEX('48C1CEA135D8511FB37E003AEBA2DE40CB43C8B44C71C3CF76E7DD72950579262436875F82AAF2E8D65DAB715A40'), UNHEX('F0F59E5A8DB2ACEB5A3F40B35F450B5724733D451D22A9FD224DCD0AE37D312A'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리리조트'),
(25, 'MERCHANT', '10015', UNHEX('2C46B3DE9509E12EA6ABD7F4D5C2EEC177985455E874001F6B468D73D0EA56A084F13C7694360FB8FFC88712E9C9'), UNHEX('EFEB3551A540F6B0BBCB2EAA648F4FD1E6672802C42A2E01CA8158EC5A7130CA'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리펜션'),
(26, 'FUND', '1006', UNHEX('1854E1030F6379E77C6060BF1675753072250EE0E01379B5EF8FCDB950EAEB24C2E3801357449DA6D7'), UNHEX('9AF9429C10E1BEA0DCCA3358CAF7B83400619C393D97540363790D4214AE78FA'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '스테이온'),
(27, 'PLATFORM', '1006', UNHEX('26FE8991D8AE80FAC4E8E57AADC767A6025276E12FD23568297CCF3B1ACDE9EC49DBFB2BF054208D396F337BD7'), UNHEX('7C33BC7BC29204E17A44ABF34950A69FE50E881FE20F7996653C3FAB2B65BB75'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '스테이온'),
(28, 'MERCHANT', '10016', UNHEX('DE459569A6192A96775D242D33A36B1476DAB55ACF9D78531C4D583E65655A18BECC738E33623D98131B00C48337'), UNHEX('B13F9EECFCD91D6DA2663F1D14AA8D283A14A15878887CD4AAEEC04F66980D9C'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온스테이호텔'),
(29, 'MERCHANT', '10017', UNHEX('A088EC2E94A27CC9D89B966DB357DB3AEFE8D5694FA6156210D25F6738790D9D2418B77E1B8C2DD3B86C48BF461B'), UNHEX('3899AC4599F0A9B85C37E2FCC10CF04A35B1EAF88A88C814D4AAA13005B9BC2F'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온스테이리조트'),
(30, 'MERCHANT', '10018', UNHEX('C1D6CF33AC5B87C9683D713FF07448E528AE99FB391FC5474CA89010CBAD70B1779025E151527D7AFB48C2504E52'), UNHEX('3DF6031EBA05A9801057DA693CDC0EB1D7EF0760BBE4A6A297EE3F8720FE6445'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온스테이펜션'),
(31, 'FUND', '1007', UNHEX('C6B597AF677A784705E836B7D0522F1B1157FD4C95516D19C4DC0A5AEAE1A3A99ADE695896DB4BC4BF'), UNHEX('F84BD8EC62446C30CF6EF6F5C14B1ADBEF13AFE7D07EEA9184E1B9EAE49A5B47'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리티켓'),
(32, 'PLATFORM', '1007', UNHEX('54EFA1127E1F9E7EBA9202EE659999FAEF5B42E86A87CA5EA8B193D6AD280CD9C80463810E846F1C400D1CC7C7'), UNHEX('D298C750D8029B8D683F769FCA5BC9E728F458E17177DD0037D3C66FFEB385A9'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리티켓'),
(33, 'MERCHANT', '10019', UNHEX('01FD1D737E74534761322DE677715E164FECBE7E526481038A3497B631B2F0A5CB77596CFB1D08415910C4F26EF1'), UNHEX('A85E2406B8C610D4C22246621F17EA7B829B57C4869E3326D8CBF224315892E9'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리공연기획'),
(34, 'MERCHANT', '10020', UNHEX('4694FFD872D696D0A352EEC1C556B52849F64D05814E5631F889C0626091D837BE8FDFFCC5CC59E6264A22A5C0F7'), UNHEX('0DC0F792519C1F48780DC34F5B84AE387269543156A767385A19CD360EDD6A5F'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리뮤지컬'),
(35, 'MERCHANT', '10021', UNHEX('4A3651007A78F1421C63B04439AF2CC884221EDE14CBD3E49D5FE03E24F851ECA627478507D6ACB66A7455D41466'), UNHEX('E7C4D880E11BF65BE9018E0E773EAF8EEBAEDB158D597EFEAD5BAEEF1C67D394'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리전시기획'),
(36, 'FUND', '1008', UNHEX('97485A979D8127BDAEFEF86C6E3CF24048A6982892B04FA35ADA225EA2488557E4FEC1B86FE3BDE162'), UNHEX('8408B7F1EE3322B0F4CB5B9D1AD20FD3CCAB0D3F97975D4831E99726D5AF0859'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '티켓온'),
(37, 'PLATFORM', '1008', UNHEX('093DF6D0251C91F1BD0C10B64A65207767DE77AE538E7E43F3CD3BC647E9E80155F13C4CDE38EE83FD6DAD2F18'), UNHEX('2306C7457A580DE504912BE2596FBB7A277E545C98BA22015F569FCF61339576'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '티켓온'),
(38, 'MERCHANT', '10022', UNHEX('52DF92551FFBC8287E3718B3490C0B1EF4360FD4B98AB34193C90D38D508638FFB36E4A63DC9271393F6B896FBBF'), UNHEX('6E308C9958097E665FD67E4BE57AA20CD54E9F05227725BEAC4E8980164E8306'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온스테이지'),
(39, 'MERCHANT', '10023', UNHEX('DC9C02AA10185A1C611D37B1BB3E4D5D68D889EC976E2971FA2006FFCBF98EF9C88DCA705AFEB857541936BD1B7D'), UNHEX('EE2AEC4FB17CF0F4B5829502813E41B0C624EE769C70A28B3584E05B107D036E'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온콘서트'),
(40, 'MERCHANT', '10024', UNHEX('A742E45E699E1C3A311DEB7655B217D7C4A6975DDF16C26ACC459491240754CFF8ED276EC4FF13F204B36B3C1D7A'), UNHEX('9047AB2757759D3063F4E60AFC4ECBDF07AE5A12A9115F8AB49C0CDA9B68D847'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온아트'),
(41, 'FUND', '1009', UNHEX('345DFA4B14E66841D9752DD78672522D131607574B5229C35A893F2A7DACECA4CC4FCA9E5A4261DF07'), UNHEX('70FBBBC75EC18D60A830077D17A07347927D9DD971403AD4095B3D5C2905A1C0'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리트립'),
(42, 'PLATFORM', '1009', UNHEX('D42FE03941277CBD96A5D67FB98760862021B0DEA8E2D5DF48567D7FB265D93F64374757DD02961F54553AE238'), UNHEX('EF72295B363125429E6C252E3159D131632FFB11A00490A0A9A463BD910E20F8'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리트립'),
(43, 'MERCHANT', '10025', UNHEX('78AD0D18E5B6DDBE1C8D63391F37A82448D48EE386F81FB2164BC812EE61D1FCAD7DDCC4234557B41DF44F69CEAA'), UNHEX('14669E2C7D8F160F6C59088A917674D5AC658CB84570C5FD165482D0CC171DC2'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리여행사'),
(44, 'MERCHANT', '10026', UNHEX('B358A56B9C952596A00E0C96E60FBB320819A4A08EB3CFDC9D5D5FE9028A0EAAD1A26F4B665D21BB8E3622048427'), UNHEX('104D12A15BFCEE6EDE3E844CB6083FCF032008C835F1D8788A35C08F2FACA88F'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리투어'),
(45, 'MERCHANT', '10027', UNHEX('B4301FDE373C0BD70CBD05A3D44CCE468E5FD2F0E961E895581995D9C56D9CC1707DCED426A5B1FBFEBF5FCD1D46'), UNHEX('FFDF2514BC8012755E481AC92578616BA489F5E4709E8BAD7B483A9D28CC4EF9'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리트래블'),
(46, 'FUND', '1010', UNHEX('EDA10422CA0AEE0A858BCBA56D984ED4BB45186B55A1FC6307699533706467D6FB27C83755F5ED0D3B'), UNHEX('21DB2FEE5B0E4D8ED0EF6C8E72505CC45041116682B7420AF58805B56594226C'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '트립온'),
(47, 'PLATFORM', '1010', UNHEX('E764FA347AB0B59D89F6620287908566A136EBC246F1260A51EB3015FEF5A68780AC0B26C36D401F84B2C02E4F'), UNHEX('88CEA1823B4B8C145A066DE172C8D8B06483BE7E3FC37290AD63DFF73E2E952A'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '트립온'),
(48, 'MERCHANT', '10028', UNHEX('59189B96275E2B3BA8561ACC9F9797813B5034E1F8384675FAD6374521861327077BD046EB458134CCA755A65808'), UNHEX('22FDFA631589158C318DA9ED3F6942832800E81BD09FCCF6DD7C866B74D77B90'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온여행사'),
(49, 'MERCHANT', '10029', UNHEX('FC9B13F3E95838EA829ED40A245284DCED06C77879FF329DC6F7EFF8D157DE41DFD7E1D9CF956AC631373BB2A0AA'), UNHEX('BE0D6E3B5B9C46EB7310EFBF10DBE77F7A63D05B6138F88B15B32D90E9AAFAF7'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온투어'),
(50, 'MERCHANT', '10030', UNHEX('AFB657574FB7F247CEA72D46D5BE3FFDCDFBC8C110400C2E8D25C9258A1E39B1718DCA4B110FF5CCA4AE229473BB'), UNHEX('D00D3612FFF5A59DFB0EB0744F55561398A4F96666B183D2A35B32A5EE128E23'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온트래블'),
(51, 'FUND', '1011', UNHEX('E6DAA8E835F4195E77230835EB622F1E2E78C77DCB37BEDA6E6F8068A73F2EEA1F057A1DC1340FB283'), UNHEX('230EF50C26E4FFBEACED7DFDFC7FC621D578C98ED50839D9ADC1CB6CA4BDD809'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리배달'),
(52, 'PLATFORM', '1011', UNHEX('D55E5F7CABD0262D9E67888ABF8EDCE293C9CFB4BC8EC09C1CF7BE8F346A99B5FB24BF028925C80CD1870467C7'), UNHEX('896CE5035E57CF91CC0057C415CA02D443EFD8475A5BFEDAC4474CE8BD197980'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리배달'),
(53, 'MERCHANT', '10031', UNHEX('C916C66E3A149322F2D54B13DE36680FCBC54631F34D517976A3F81E5B79C11B972D1D1E280E08BB1BAF5F0463DA'), UNHEX('742EE60D030D7350556E1EAEB077490C44F0B02BD822506CCE0BD1E5B57296A6'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리치킨'),
(54, 'MERCHANT', '10032', UNHEX('84053A27F2810FDDFA6CEC3363828C94E6466EE286923F6D985336F9E6772215CF81574E916D961001C40D32810D'), UNHEX('1AFB64F76CCF850690CEB9D56640F4C90EF1F3CA8D4B101D676ED48D289AE311'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리피자'),
(55, 'MERCHANT', '10033', UNHEX('C5B0E7EC52BDA67633E8273AD4A37B87DAED4DFC886AD94F6FDE84D93C1D52CBF50F3C63048A426D895DDA3CCEBF'), UNHEX('DA2877E6B109110585AA24E749B67A4C1314EDF00E3678FC23180789CBF91AD5'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '두리분식'),
(56, 'FUND', '1012', UNHEX('05A378F16EDCF42A2FE27B8F2D3CDFFEE2CD4A703EC6FE173968D30EAD8D6552E46C7F9D78C773866B'), UNHEX('A7B7FFBDEE7A6882F6D31278CBE5350D95B25DACBF08BAB050722CB0CC5293CF'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '배달온'),
(57, 'PLATFORM', '1012', UNHEX('8548865045A3773D02F3C37B18A2F9C1728992B09987039E1CCAF3B92FC102F3912D85AE5C00D99FECBC4D9502'), UNHEX('B8F117325B21CFF7E71C47EF7C6BE7D45AE4DBC812656479D560F949DBCEDD6C'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '배달온'),
(58, 'MERCHANT', '10034', UNHEX('B0724152DDE3873448F6737F6469C20E3898376C767E950CF26D9C9DF372CB2775777FF446B2CAD44EB15C00A070'), UNHEX('D247836B120D1CCCAE136CADC95DE1F4630787FD3A6ED19B8AF9BB7B7A19AFAC'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온치킨'),
(59, 'MERCHANT', '10035', UNHEX('6444FDC7621342964AB56B9BBEF25A6D3F6428B4A2640EE964F2927E6329D4AE491169DC80F0C7D244E13A902FAE'), UNHEX('95B8E2C74E5C5378E2E07A49BBB162606CD9FBC9993B7E163D6CAD7F1F942F59'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온피자'),
(60, 'MERCHANT', '10036', UNHEX('1FDE0CFEA0D3B2C09A11800367CD43C03515B6A09DBBD8415FD7444A1AEF46082F7C9E976736C2C19D36233737E9'), UNHEX('98881B704306E6321C59B923B4225F9CBCA3613B0955AD05295A2342FB688C5B'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', '온분식'),
(61, 'PG_RETURN', 'PG-001', UNHEX('593BDC05E822523D2211B5F818C71C7E702FBB34CF28B22324EDF32BE597EA2E79535FD49DA49A33AB5B0FCD'), UNHEX('E62E839B919E5D0A9BC3F4D3BDB012D6CA17819A0A753B69124267F649ECE7D1'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', 'PG-001'),
(62, 'PG_RETURN', 'PG-002', UNHEX('783A4ABF2FBA5ED958A58590A268234A0FB212297C6BA8390E7E59DB667C175997163DF56280ADDDFBE54222'), UNHEX('64E17C468281E52F17E815EDBC4F078963D99448ED0F31B6CC9875D3B686331D'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', 'PG-002'),
(63, 'EXTERNAL_CLEARING', 'EXTERNAL_CLEARING', UNHEX('3978B88A44EB3E8494D8DEAF339280206DAD040960212D41C4705B17AD2032EEE0BC1CDE0FAEAD7C874CBB2B'), UNHEX('618583AB7E5E76CE4D4F5DF7BC475C79F3EDF4AA90C5718692DE017B9A431B19'), 0, 0, 'ACTIVE', '2026-01-01 00:00:00.000', 'EXTERNAL_CLEARING');
INSERT INTO `bank_settlement_db`.`platform` (`platform_id`, `platform_code`, `platform_name`, `industry_id`, `settlement_account_id`, `status`, `created_at`) VALUES
(1001, 'PLT-AIR-001', '두리항공', 1, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1002, 'PLT-AIR-002', '하늘투어', 1, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1003, 'PLT-PHM-001', '두리메디', 2, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1004, 'PLT-PHM-002', '메디링크', 2, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1005, 'PLT-ACC-001', '두리스테이', 3, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1006, 'PLT-ACC-002', '스테이온', 3, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1007, 'PLT-PRF-001', '두리티켓', 4, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1008, 'PLT-PRF-002', '티켓온', 4, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1009, 'PLT-TRV-001', '두리트립', 5, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1010, 'PLT-TRV-002', '트립온', 5, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1011, 'PLT-DLV-001', '두리배달', 6, NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(1012, 'PLT-DLV-002', '배달온', 6, NULL, 'DRAFT', '2026-01-01 00:00:00.000');
INSERT INTO `bank_settlement_db`.`merchant` (`merchant_id`, `platform_id`, `external_merchant_id`, `merchant_code`, `merchant_name`, `settlement_account_id`, `status`, `created_at`) VALUES
(10001, 1001, 'SEL-AIR-001-001', 'MCT-AIR-001-001', '두리스카이항공', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10002, 1001, 'SEL-AIR-001-002', 'MCT-AIR-001-002', '두리블루항공', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10003, 1001, 'SEL-AIR-001-003', 'MCT-AIR-001-003', '두리윈드항공', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10004, 1002, 'SEL-AIR-002-001', 'MCT-AIR-002-001', '하늘스타항공', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10005, 1002, 'SEL-AIR-002-002', 'MCT-AIR-002-002', '하늘웨이항공', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10006, 1002, 'SEL-AIR-002-003', 'MCT-AIR-002-003', '하늘플라이항공', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10007, 1003, 'SEL-PHM-001-001', 'MCT-PHM-001-001', '두리제약', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10008, 1003, 'SEL-PHM-001-002', 'MCT-PHM-001-002', '두리팜', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10009, 1003, 'SEL-PHM-001-003', 'MCT-PHM-001-003', '두리의약유통', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10010, 1004, 'SEL-PHM-002-001', 'MCT-PHM-002-001', '링크제약', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10011, 1004, 'SEL-PHM-002-002', 'MCT-PHM-002-002', '링크팜', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10012, 1004, 'SEL-PHM-002-003', 'MCT-PHM-002-003', '링크의약유통', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10013, 1005, 'SEL-ACC-001-001', 'MCT-ACC-001-001', '두리호텔', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10014, 1005, 'SEL-ACC-001-002', 'MCT-ACC-001-002', '두리리조트', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10015, 1005, 'SEL-ACC-001-003', 'MCT-ACC-001-003', '두리펜션', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10016, 1006, 'SEL-ACC-002-001', 'MCT-ACC-002-001', '온스테이호텔', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10017, 1006, 'SEL-ACC-002-002', 'MCT-ACC-002-002', '온스테이리조트', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10018, 1006, 'SEL-ACC-002-003', 'MCT-ACC-002-003', '온스테이펜션', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10019, 1007, 'SEL-PRF-001-001', 'MCT-PRF-001-001', '두리공연기획', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10020, 1007, 'SEL-PRF-001-002', 'MCT-PRF-001-002', '두리뮤지컬', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10021, 1007, 'SEL-PRF-001-003', 'MCT-PRF-001-003', '두리전시기획', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10022, 1008, 'SEL-PRF-002-001', 'MCT-PRF-002-001', '온스테이지', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10023, 1008, 'SEL-PRF-002-002', 'MCT-PRF-002-002', '온콘서트', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10024, 1008, 'SEL-PRF-002-003', 'MCT-PRF-002-003', '온아트', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10025, 1009, 'SEL-TRV-001-001', 'MCT-TRV-001-001', '두리여행사', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10026, 1009, 'SEL-TRV-001-002', 'MCT-TRV-001-002', '두리투어', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10027, 1009, 'SEL-TRV-001-003', 'MCT-TRV-001-003', '두리트래블', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10028, 1010, 'SEL-TRV-002-001', 'MCT-TRV-002-001', '온여행사', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10029, 1010, 'SEL-TRV-002-002', 'MCT-TRV-002-002', '온투어', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10030, 1010, 'SEL-TRV-002-003', 'MCT-TRV-002-003', '온트래블', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10031, 1011, 'SEL-DLV-001-001', 'MCT-DLV-001-001', '두리치킨', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10032, 1011, 'SEL-DLV-001-002', 'MCT-DLV-001-002', '두리피자', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10033, 1011, 'SEL-DLV-001-003', 'MCT-DLV-001-003', '두리분식', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10034, 1012, 'SEL-DLV-002-001', 'MCT-DLV-002-001', '온치킨', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10035, 1012, 'SEL-DLV-002-002', 'MCT-DLV-002-002', '온피자', NULL, 'DRAFT', '2026-01-01 00:00:00.000'),
(10036, 1012, 'SEL-DLV-002-003', 'MCT-DLV-002-003', '온분식', NULL, 'DRAFT', '2026-01-01 00:00:00.000');
INSERT INTO `bank_interface_db`.`interface_platform` (`platform_id`, `pg_id`, `pg_merchant_id`, `fund_account_id`, `payout_delay_days`, `payout_time`, `holiday_dates`, `policy_version`, `status`, `updated_at`, `payout_day_unit`, `weekly_terms`) VALUES
(1001, 'PG-001', 'MID-AIR-001', 1, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1002, 'PG-002', 'MID-AIR-002', 6, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1003, 'PG-002', 'MID-PHM-001', 11, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1004, 'PG-001', 'MID-PHM-002', 16, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1005, 'PG-001', 'MID-ACC-001', 21, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1006, 'PG-002', 'MID-ACC-002', 26, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1007, 'PG-002', 'MID-PRF-001', 31, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1008, 'PG-001', 'MID-PRF-002', 36, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1009, 'PG-001', 'MID-TRV-001', 41, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1010, 'PG-002', 'MID-TRV-002', 46, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1011, 'PG-002', 'MID-DLV-001', 51, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL),
(1012, 'PG-001', 'MID-DLV-002', 56, NULL, NULL, NULL, 1, 'DRAFT', '2026-01-01 00:00:00.000', NULL, NULL);

-- 기존 모의 계정계 수취계좌를 사전 인증한 초기 등록 데이터. 플랫폼/입점사 상태 및 계약 심사는 변경하지 않음.
INSERT INTO `bank_settlement_db`.`settlement_account` (`account_id`, `owner_type`, `bank_code`, `bank_name`, `account_number`, `account_holder`, `is_verified`, `status`, `created_at`, `platform_id`, `merchant_id`, `core_account_id`) VALUES
(1, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('D5F90AD8D54FD59EBAAFBBEBCE2421F8778401AE09CA46B6F4D7505D67783975272472046760262CA1ABBDA334'), '두리항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1001, NULL, 2),
(2, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('DF3D68727994F9C9BD78D36B7FB9FBBE219EB715C743374FF3893C9D982600D50383AB94834C45FEE33DEB5DF31A'), '두리스카이항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10001, 3),
(3, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('5034FD87FA33A4D6ADAA1EE7D60F58B7CC1BDD5E25CC17632927499F58A2F4E075AF5408965FF5CD6DE8875B77B6'), '두리블루항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10002, 4),
(4, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('9593DFA1784008EDA541F05794584751CB79D246A9F5ED782C3B62C142E879514EE2F3147C57E615D6420AE0E8CF'), '두리윈드항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10003, 5),
(5, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('DAFC4D08D7165EDE3740AF7C6D9AF0B7121DBD0A4405D6E64DBBEE5172E61AAA75E5D79DF927A6A73191501D37'), '하늘투어', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1002, NULL, 7),
(6, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('9E5D9084F703D4ED8B928BD1258397BB39F337101D11C0AAF7D193C51AB53491D39E3A022AA4E0C1900064331690'), '하늘스타항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10004, 8),
(7, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('53A85E4B32972CE18EFE93D82972E3715FC91DE9827FDF865B07CC5CA52487798752FF6E3C882B47D07495BBEF0D'), '하늘웨이항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10005, 9),
(8, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('95BA72BE25C773F3AADAF6FBC0BBFF860648A21C3C40B71B9CEFD9FB2DAA1195EA67CE7707D8EC265A72C45D92C1'), '하늘플라이항공', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10006, 10),
(9, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('F1466387918D136224C702241321CC0ACB88F58DE63B1A816DE93A18344023006DB1587BB1F827D056C534FD1C'), '두리메디', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1003, NULL, 12),
(10, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('5D2EEAC55B0131FB28902EC9FA20AD627DA291F74FCAB5207258224B866AFA04767C73857A2E17A513AA746C0FAA'), '두리제약', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10007, 13),
(11, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('7DD0AFE765A98107873736D8D875C8803AF3BEACA5D489D1B8BA498A764465D6163A19037FC82651D6C6CFEB4100'), '두리팜', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10008, 14),
(12, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('D30321058B755D347513843E2D5F31B0322DE55DC938A11C0A5D048ADA26FA3B899A34E0D343F5C6AD19DC89E498'), '두리의약유통', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10009, 15),
(13, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('45EE55F6925D7E677B638A338849A0079847E576C854832713372AC1393B43C70AEEEEE8D03DE340146535B8CE'), '메디링크', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1004, NULL, 17),
(14, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('EA67595C711E9D18959F37889F77057B592863BAE776DF28CCFB8B32A243CF5976FD23762E5DDE9A4ABB1A895B5A'), '링크제약', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10010, 18),
(15, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('E10F31CC683685DB450C696162C71ED45F09B1A1D84C142674B551E324A9436137880412418756EA55C88BC8A246'), '링크팜', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10011, 19),
(16, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('F14F837772C62A0A900A767BDC741634740BFA2146B05BCD120B473D155FCFBBAC681AEEA5F697768F48470B5053'), '링크의약유통', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10012, 20),
(17, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('819A5FA512ECF126BB1534824EE0F37719C1EEAE38CCE4ED7D5633C9C2612B22384D410D7C0A6E1F6DE21A09D6'), '두리스테이', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1005, NULL, 22),
(18, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('E8BE8D2628553EF17AF82F786665929B7152457E11008F0CBCF115A8D225C66C8A66BC8E48E6BCAFA4892A5379C4'), '두리호텔', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10013, 23),
(19, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('A8FB8E3598851A5CC5763F841FDC07377C31B293E549E1EDA44E5902C2C5FE8FFF7B4D12E3C9F55D3C4C2E147F0C'), '두리리조트', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10014, 24),
(20, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('FCC64DF9DAD09BA9AA441D9F69BDE5654519EF9033874ACD5EC2033A6BB2B1D231CB77811CD55EE4937EAE89091B'), '두리펜션', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10015, 25),
(21, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('B247F69177C5E060DD304A8D14D8C8BC7D8513E29206E58722F43D989CFA4DEAD44360EBD21EAEB3748DD1041E'), '스테이온', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1006, NULL, 27),
(22, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('E69735B50345F4EDAF41A40263AA0E027146A272FD0F73D08902202EE793999E947D6BA533BA51126292C6E9BEFE'), '온스테이호텔', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10016, 28),
(23, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('B867783FA6667CA3651653D3066D66CCF101E4A3E564B14FC43E46748274F6FC79B6965F814DA01D48ED971C6169'), '온스테이리조트', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10017, 29),
(24, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('299AF01FFE3B532D9924681460B81853FB2B2A113DD31CDDF3DBA493FE6BF75B6D02C410C64672B56C6D6B8129F7'), '온스테이펜션', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10018, 30),
(25, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('4CCDF67EA9ACE5F9F072A70C132708C7ACA6A29306DEF10775274A000088A152A5B55FEB504A29EB2DB234E395'), '두리티켓', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1007, NULL, 32),
(26, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('9CE082BA6980FF85AE44F72E2F93F4BE0512646BFBD49BDBABEA81F37EFF3347BB1B161B06603D71CD9AA2F5916B'), '두리공연기획', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10019, 33),
(27, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('C77B545B370054C29C63AE90AD4150593EE8D03FD8FBAD8982BFA17DAEE1C8F396319CF43975BE4356EF8C88B01B'), '두리뮤지컬', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10020, 34),
(28, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('079052C55C171854541D166E20B8EA6094B417E5B4B02D5A0A20DF573C8A53D456DE6E363E6CCF68F1E7D8EE6C32'), '두리전시기획', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10021, 35),
(29, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('016373F8CB8015D98B915361B87644E5083D28E17F9A7E59A9E221258DBBD794907A9B355AFF078369B48F0331'), '티켓온', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1008, NULL, 37),
(30, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('721F17BF451E1AAA5EE3ABFD3E54BD9D14B25FF8DD5347CD67DB0636750D8C283AC78C6A6C863CFC3C321CDB5D0F'), '온스테이지', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10022, 38),
(31, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('7DCE712D283D22F01E306C1576F2A79A22D7FA71DCD04A9E363C21C47AE68FDA739BA1270DADA9177802C96FD493'), '온콘서트', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10023, 39),
(32, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('E70B8791DF3FE9756C06D28EC61E473F11E680A855ADB9E4F846408436E0E2523AFDF8F8522902D34B47CECAD835'), '온아트', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10024, 40),
(33, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('38F77405489DFA3232939ED251FD088A4FCA0A0660113E1BBEB564931AE120284518327E3642034D92AB728FE8'), '두리트립', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1009, NULL, 42),
(34, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('49503FD9F46A5981548EB088D874029343994483158231DFC99DF450533F890DD0BB77C329EB1AA63F078CB18DC2'), '두리여행사', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10025, 43),
(35, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('99079EB675AE9A5177AF548B629CE7B68C73FE70672CF2EDC42C9FDAEF94C684920F7708DE96132AFB811380A3F5'), '두리투어', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10026, 44),
(36, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('87FA0077BABE63626DFC8345D7BF42BA33C564FECC64B722DDF815804866D9E2C6F1D718BD3A793EA20EA32E5896'), '두리트래블', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10027, 45),
(37, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('546DDA2CEB7888F60D8940A20A6D757D5669C59450C3503A93166502F20391EF550077FCAC30647DDB5AA68868'), '트립온', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1010, NULL, 47),
(38, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('6BDACAE2BE0C81D885ED94DA972097BD5A41A8D8C2659A9C28B42AE76DBE17E088BBC81E34645E4F052983926C86'), '온여행사', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10028, 48),
(39, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('295D5302CAEEDF016B755EEE46B11677223FC536658F8C78E76F5614AA78BF5C161F6D9CB8669514F8A0D7C0CAC3'), '온투어', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10029, 49),
(40, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('5A5FCFA49B1D0EB7E92D7CF8C9628940B0CA9B523A8C5A943AA5771794F05C844E81E499B5CC1B5C48282909C99B'), '온트래블', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10030, 50),
(41, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('E8B28D266DF93A21A1E2A8F07DA7BA0A83EAB8FC881DCDF619D70D13CCEC63F16C9E4FBAF76D2A7F04F576B128'), '두리배달', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1011, NULL, 52),
(42, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('642EAD81BEE6260F577124E3FC03D8061DEAFD5BD272B293BA695810972029E73FD3CDEF5E0263CB4F238557BBEC'), '두리치킨', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10031, 53),
(43, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('7BB6D8923ACDAFBDE28E1CEB39F7B8AEE8784184FE7077CABBB8BE5362FD6DD071A00F8027DB3B6C194E76645787'), '두리피자', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10032, 54),
(44, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('2D745F0F7A33628E0EEEDDEC2B85C93AEE750A1A359F6F62F601B2CD0EB5F2DCF4B2D2C76BAE2ECC480A99FE4009'), '두리분식', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10033, 55),
(45, 'PLATFORM', 'MOCK_BANK', '우리은행(모의)', UNHEX('DAEE16379C5F75F144D6E2D2C19F973057DB8D53CFEE81907C5018B69860B1383A746EF9C08E7D98AD65BC8F85'), '배달온', 1, 'ACTIVE', '2026-01-01 00:00:00.000', 1012, NULL, 57),
(46, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('A5C89FCEBF950A15F171FA00F9DEE50360E042038336D69C4FDE24E501A775BA45CCA982218B40DD531A53C20742'), '온치킨', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10034, 58),
(47, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('37EF58C1D6134B3E6D099E8C1335CF35E05FC1CB865F8DCDCA185B43B358CA1758952FFCB59D69FAF821BE96DD50'), '온피자', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10035, 59),
(48, 'MERCHANT', 'MOCK_BANK', '우리은행(모의)', UNHEX('21D84A1E1B686B76F25D832523B49A627C8E6E35F06F06F315A065BBFA915BD649B1195E36A48B3FCBA844A6A2C3'), '온분식', 1, 'ACTIVE', '2026-01-01 00:00:00.000', NULL, 10036, 60);
UPDATE `bank_settlement_db`.`platform` p JOIN `bank_settlement_db`.`settlement_account` s ON s.platform_id=p.platform_id AND s.owner_type='PLATFORM' SET p.settlement_account_id=s.account_id;
UPDATE `bank_settlement_db`.`merchant` m JOIN `bank_settlement_db`.`settlement_account` s ON s.merchant_id=m.merchant_id AND s.owner_type='MERCHANT' SET m.settlement_account_id=s.account_id;

-- 담당자: 최종관 / 날짜: 2026-12-05
-- 기능: 은행 담당자 로그인 계정 3개(승인·플랫폼 등록·정산)를 만듭니다. 누리항공에 연결되는 계정은 누리항공 데이터 뒤에서 만듭니다.
INSERT INTO `bank_settlement_db`.`user_account` (`user_id`, `username`, `password_hash`, `role`, `is_active`, `created_at`, `platform_id`, `merchant_id`) VALUES
(1, 'bank_approver', '$2y$12$GI0OsSicN3h6i4vMDwhJSO1DsGBKjD8E3eVerwB492RTgrPPezQw6', 'BANK_APPROVER', 1, '2026-01-01 00:00:00.000', NULL, NULL),
(4, 'bank_register', '$2y$12$smFNs6PSnELNnqdVnVNLY.ZkYzFg2UXxWSk.y.Y99yee75N.8svxy', 'BANK_REGISTRAR', 1, '2026-01-01 00:00:00.000', NULL, NULL),
(5, 'bank_settlement', '$2y$12$KbU4VNrc99DxzoNQz29FNOJOdqjw2JMlbzmj8j3IZ2JAolMqCiDkC', 'BANK_OPERATOR', 1, '2026-01-01 00:00:00.000', NULL, NULL);
-- AIR/PHM 4개 플랫폼은 운영 가능, 나머지는 목록·등록·중지 상태 사례다.
UPDATE platform SET status=CASE WHEN platform_id BETWEEN 1001 AND 1004 THEN 'ACTIVE'
                               WHEN MOD(platform_id,2)=0 THEN 'SUSPENDED' ELSE 'DRAFT' END;
UPDATE merchant SET status=CASE WHEN merchant_id=10003 THEN 'DRAFT'
                               WHEN merchant_id=10012 THEN 'SUSPENDED'
                               WHEN platform_id BETWEEN 1001 AND 1004 THEN 'ACTIVE'
                               WHEN MOD(platform_id,2)=0 THEN 'SUSPENDED' ELSE 'DRAFT' END;
UPDATE bank_interface_db.interface_platform i JOIN platform p ON p.platform_id=i.platform_id
SET i.status=p.status;
-- 계좌 미확인/중지로 인한 지급 불가 사례. 다른 필수 참조는 보존한다.
UPDATE settlement_account SET is_verified=0 WHERE merchant_id=10011;
UPDATE settlement_account SET status='INACTIVE' WHERE merchant_id=10012;
COMMIT;


/**
 * 담당자: 김수아
 * 날짜: 2026-11-29
 * 기능: 02 마스터 적재 이후 업종별 정산 법령 근거를 적재하는 seed.sql
 */
-- AI 초안의 업종별 입력과 근거 선택 메모. 이 부분은 데이터베이스에 적재되지 않습니다.
-- 숙박: 판매·중개 당사자, 숙소 계좌, 인원 추가비용, 체크아웃 증빙, 지급 D+N, 성수기·귀책 취소, 보류 권한 확인.
-- 항공: 발권 판매자와 실제 운송인, 운임 총액과 결제수수료 구분, 발권·출발·탑승 이벤트, 공급사 지급 D+N,
--       국내·국제 운송 취소·지연 및 미사용 항공권 고지, 환불 처리와 보류 권한 확인.
-- 의약품: 판매 자격, 구매자·공급자·계좌, 거래 수수료, 수령과 검수 증빙, 지급기한 적용 여부와 총구매액,
--         병원 B2B 반품·대금조정 계약과 의약품 공급규율 구분, 보류 권한 확인.
-- 여행: 여행주최자·대리점·공급사 역할, 약정 수수료, 계약서 및 출발·종료 증빙, 여행대금과 공급사 지급 구분,
--       국내·국외·출발 전후 취소 및 귀책, 상계와 보류 권한 확인.
-- 문화·티켓: 주최자·예매처·수취 계좌, 예매 수수료, 예매·공연 완료 이벤트, 주최자 지급 D+N,
--            공연·영화·콘텐츠 유형별 취소·환불 및 고지 증빙, 보류 권한 확인.
-- 배달: 음식 대금·배송 대가·수취자 분리, 배송비와 플랫폼 수수료 근거, 인도·배달 완료 증빙,
--       입점사 지급 D+N, 인접지역 음식료 예외 및 상품 하자·운송 손해, 보류 권한 확인.
-- 입력·근거 부족 시 해당 수취인·요율·이벤트·기한·정산 차감·보류율을 확인 필요 상태로 돌립니다.

-- SAFE 정산. 2026-12-01 기준 법령 근거 101행. 대상 bank_settlement_db.
-- 업종별 적재 예상: COMMON 35, ACC 8, AIR 14, PHM 13,
-- TRV 14, PRF 8, DLV 9. COMMON은 거래 유형별 적용 조건을 확인해 사용합니다.
-- 업무 규칙에서 구분할 거래 관계
-- 초안 6개 필수 항목에 대한 적용 경계(ACC/AIR/PHM/TRV/PRF/DLV 전부):
-- recipients: 업종별 영업자·공급자와 COMMON 중개자 규정으로 후보 역할 식별. 실제 지급 상대방은 계약·계좌로 확정.
-- fee_policy: 소비자 가격·결제수수료 고지 및 위임 보수/배송대가의 조건부 규율. 플랫폼별 수수료율·상한·하한은 계약 확인.
-- confirm_rule: 결제 확인, 공급·출하·관람 정보와 소비자 거래기록은 증빙 근거. 플랫폼 정산 확정 이벤트는 계약·운영 규칙 확인.
-- settlement_cycle: PHM 제47조제8항은 약국/의료기관의 공급자 대금 지급에 한정. 그 외 플랫폼의 지급 주기·D+N은 계약 확인.
-- refund_policy: 전자상거래법 적용 범위와 업종별 소비자분쟁해결기준을 확인. 소비자 환급과 입점사 정산 차감은 별개.
-- custom_fields: 각 도메인 법령이 요구하는 운임 총액, 숙박요금, 의약품 공급내역, 여행업 보험, 공연정보, 배송약관 등을 후보로 사용.
-- 법령에 없는 확정 수치나 이벤트에 law_id를 붙이지 않습니다. 법령 근거가 없다는 사실도 초안에 명시해야 합니다.
-- recipients: 매출 수취인(계약), 의약품 공급자(약사법 직접 거래), 예치대금 지급 상대방(에스크로)
-- fee_policy: 계약 수수료, 카드가맹점 수수료, 전자금융결제 수수료의 고지·전가 규율을 각각 적용
-- confirm_rule: PG 승인·전자지급 효력·서비스 이행 완료·에스크로 수령 통보를 개별 이벤트로 처리
-- settlement_cycle: 계약의 지급기산점·일수·영업일 기준, 의약품 구매자 지급기한, 에스크로 지급·통보 요건을 구분
-- refund_policy: 소비자 환급·지연배상·결제업자 상계 및 업종별 분쟁기준을 확인. 입점사 차감은 계약 확인
-- hold_policy(플랫폼): 약관·동시이행·하위 PG 위험평가 관련 조건 검토. 보류율·기간·권한은 담당자 계약 확인
-- 2026-12-17 시행 예정 전자금융거래법 정산대상금액 외부관리 규정은 미포함
-- 의약품 지연이율 고시 제2020-140호의 옛 약사법 인용 항 번호와 현행 위임 관계는 검토가 남아 고시 요율 미포함
-- 기존 동일 키는 보존. 단, 이전 seed의 별표 9건과 본문 해시/메타데이터가 일치하는 경우에만 본문 형식을 갱신.

-- 기준일 2026-12-01 (KST). 기존 seed 64행 유지, 공식 조문 37행 추가.
-- MySQL 8.4 | UTF-8. Backend ZIP의 mysql/init/bank/00-init.sql 및 JDBC URL은 bank_settlement_db를 사용합니다.
-- 이 SQL은 bank_settlement_db.law에 적재합니다. 임의의 다른 스키마에 복사하지 마세요.
-- mysql CLI에서 --force 없이 실행하세요.
SET NAMES utf8mb4;
SELECT DATABASE() AS selected_schema;
SHOW CREATE TABLE bank_settlement_db.industry;
SHOW CREATE TABLE bank_settlement_db.law;
-- 업종/플랫폼/입점사/계좌/사용자 마스터는 02_seed_bank_db.sql에서 전량 적재한다.
-- 이 파일은 마스터를 중복 INSERT/UPDATE하지 않는다. 아래 조회는 05 실행 전 참조값 확인용이다.
SELECT industry_id, industry_code, industry_name, is_active
FROM bank_settlement_db.industry WHERE industry_id BETWEEN 1 AND 6 ORDER BY industry_id;
SELECT p.platform_id, p.platform_code, p.industry_id, p.status, COUNT(m.merchant_id) AS merchant_rows
FROM bank_settlement_db.platform p
LEFT JOIN bank_settlement_db.merchant m ON m.platform_id=p.platform_id
WHERE p.platform_id BETWEEN 1001 AND 1004
GROUP BY p.platform_id,p.platform_code,p.industry_id,p.status ORDER BY p.platform_id;
SELECT user_id, role, is_active FROM bank_settlement_db.user_account WHERE user_id=1;
-- 예상: AIR(1), PHM(2), 플랫폼 1001~1004 각각 입점사 3개, user_id=1 BANK_APPROVER.

-- 법령 category도 동일 코드로 옮깁니다. law_id와 템플릿의 law_refs는 그대로 보존됩니다.
-- 새 코드로 동일 UNIQUE 키가 이미 존재하면 중복 키 오류로 중단하고 수동 검토합니다.
SELECT category, COUNT(*) AS rows_before_code_change
FROM bank_settlement_db.law
WHERE category IN ('AIRLINE','PHARMA','ACCOMMODATION','CULTURE','TRAVEL','DELIVERY')
GROUP BY category ORDER BY category;
UPDATE bank_settlement_db.law
SET category = CASE category
  WHEN 'AIRLINE' THEN 'AIR' WHEN 'PHARMA' THEN 'PHM'
  WHEN 'ACCOMMODATION' THEN 'ACC' WHEN 'CULTURE' THEN 'PRF'
  WHEN 'TRAVEL' THEN 'TRV' WHEN 'DELIVERY' THEN 'DLV' END
WHERE category IN ('AIRLINE','PHARMA','ACCOMMODATION','CULTURE','TRAVEL','DELIVERY');
DROP TEMPORARY TABLE IF EXISTS bank_settlement_db.safe_law_seed_stage;
CREATE TEMPORARY TABLE bank_settlement_db.safe_law_seed_stage (
  category VARCHAR(32) NOT NULL,
  law_type VARCHAR(32) NOT NULL,
  law_name VARCHAR(255) NOT NULL,
  provision VARCHAR(255) NOT NULL,
  version_label VARCHAR(128) NOT NULL,
  effective_from DATE NOT NULL,
  source_text LONGTEXT NOT NULL,
  source_url VARCHAR(2048) NOT NULL,
  verified_at DATE NULL,
  UNIQUE KEY stage_identity (category,law_type,law_name,provision,version_label)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
-- PHARMA: 의약품 공급자와 병원(의료기관 개설자) 간 B2B 구매대금.
-- DELIVERY: 음식 주문 플랫폼과 음식점 입점사 간 계약 및 소비자 주문.
-- 소비자 환급 의무와 입점사 지급기한을 혼동하지 마세요.
-- 법이 요율·정산 D+N·확정 이벤트·보류율을 정하지 않은 경우 계약 확인 필요.
-- 동일 법령의 COMMON은 해당 거래에 적용 조건이 충족되는 경우에만 사용.
-- 별표: 분쟁 유형과 해결 기준은 화살표(→)로 연결하고, 비고 및 예외 조건을 분리했습니다.
-- PDF의 반복 표 머리글/쪽 표식/공백을 제거하고 줄바꿈으로 분리된 단어를 복원했습니다. 기존 조문과 수치, 출처는 유지합니다.
-- CULTURE의 인터넷콘텐츠업 이용계약은 티켓 예매 거래와 달라 본 버전에서 제외합니다.
-- 이전 seed와 정확히 일치하는 별표 본문만 갱신. 다른 충돌은 아래 SELECT로 확인. 기존 law_id는 보존.

INSERT INTO bank_settlement_db.safe_law_seed_stage (category, law_type, law_name, provision, version_label, effective_from, source_text, source_url, verified_at) VALUES
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제17조(청약철회등)', '법률 제21312호', '2026-07-21', '제17조(청약철회등) ① 통신판매업자와 재화등의 구매에 관한 계약을 체결한 소비자는 다음 각 호의 기간(거래당사자가 다음 각 호의 기간보다 긴 기간으로 약정한 경우에는 그 기간을 말한다) 이내에 해당 계약에 관한 청약철회등을 할 수 있다.
1. 제13조제2항에 따른 계약내용에 관한 서면을 받은 날부터 7일. 다만, 그 서면을 받은 때보다 재화등의 공급이 늦게 이루어진 경우에는 재화등을 공급받거나 재화등의 공급이 시작된 날부터 7일
2. 제13조제2항에 따른 계약내용에 관한 서면을 받지 아니한 경우, 통신판매업자의 주소 등이 적혀 있지 아니한 서면을 받은 경우 또는 통신판매업자의 주소 변경 등의 사유로 제1호의 기간에 청약철회등을 할 수 없는 경우에는 통신판매업자의 주소를 안 날 또는 알 수 있었던 날부터 7일
3. 제21조제1항제1호 또는 제2호의 청약철회등에 대한 방해 행위가 있는 경우에는 그 방해 행위가 종료한 날부터 7일
② 소비자는 다음 각 호의 어느 하나에 해당하는 경우에는 통신판매업자의 의사에 반하여 제1항에 따른 청약철회등을 할 수 없다. 다만, 통신판매업자가 제6항에 따른 조치를 하지 아니하는 경우에는 제2호부터 제5호까지의 규정에 해당하는 경우에도 청약철회등을 할 수 있다.
1. 소비자에게 책임이 있는 사유로 재화등이 멸실되거나 훼손된 경우. 다만, 재화등의 내용을 확인하기 위하여 포장 등을 훼손한 경우는 제외한다.
2. 소비자의 사용 또는 일부 소비로 재화등의 가치가 현저히 감소한 경우
3. 시간이 지나 다시 판매하기 곤란할 정도로 재화등의 가치가 현저히 감소한 경우
4. 복제가 가능한 재화등의 포장을 훼손한 경우
5. 용역 또는 「문화산업진흥 기본법」 제2조제5호의 디지털콘텐츠의 제공이 개시된 경우. 다만, 가분적 용역 또는 가분적 디지털콘텐츠로 구성된 계약의 경우에는 제공이 개시되지 아니한 부분에 대하여는 그러하지 아니하다.
6. 그 밖에 거래의 안전을 위하여 대통령령으로 정하는 경우
③ 소비자는 제1항 및 제2항에도 불구하고 재화등의 내용이 표시ㆍ광고의 내용과 다르거나 계약내용과 다르게 이행된 경우에는 그 재화등을 공급받은 날부터 3개월 이내, 그 사실을 안 날 또는 알 수 있었던 날부터 30일 이내에 청약철회등을 할 수 있다.
④ 제1항 또는 제3항에 따른 청약철회등을 서면으로 하는 경우에는 그 의사표시가 적힌 서면을 발송한 날에 그 효력이 발생한다.
⑤ 제1항부터 제3항까지의 규정을 적용할 때 재화등의 훼손에 대하여 소비자의 책임이 있는지 여부, 재화등의 구매에 관한 계약이 체결된 사실 및 그 시기, 재화등의 공급사실 및 그 시기 등에 관하여 다툼이 있는 경우에는 통신판매업자가 이를 증명하여야 한다.
⑥ 통신판매업자는 제2항제2호부터 제5호까지의 규정에 따라 청약철회등이 불가능한 재화등의 경우에는 그 사실을 재화등의 포장이나 그 밖에 소비자가 쉽게 알 수 있는 곳에 명확하게 표시하거나 시험 사용 상품을 제공하는 등의 방법으로 청약철회등의 권리 행사가 방해받지 아니하도록 조치하여야 한다. 다만, 제2항제5호 중 디지털콘텐츠에 대하여 소비자가 청약철회등을 할 수 없는 경우에는 청약철회등이 불가능하다는 사실의 표시와 함께 대통령령으로 정하는 바에 따라 시험 사용 상품을 제공하는 등의 방법으로 청약철회등의 권리 행사가 방해받지 아니하도록 하여야 한다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1029561577', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제18조(청약철회등의 효과)', '법률 제21312호', '2026-07-21', '제18조(청약철회등의 효과) ① 소비자는 제17조제1항 또는 제3항에 따라 청약철회등을 한 경우에는 이미 공급받은 재화등을 반환하여야 한다. 다만, 이미 공급받은 재화등이 용역 또는 디지털콘텐츠인 경우에는 그러하지 아니하다.
② 통신판매업자(소비자로부터 재화등의 대금을 받은 자 또는 소비자와 통신판매에 관한 계약을 체결한 자를 포함한다. 이하 제2항부터 제10항까지의 규정에서 같다)는 다음 각 호의 어느 하나에 해당하는 날부터 3영업일 이내에 이미 지급받은 재화등의 대금을 환급하여야 한다. 이 경우 통신판매업자가 소비자에게 재화등의 대금 환급을 지연한 때에는 그 지연기간에 대하여 연 100분의 40 이내의 범위에서 「은행법」에 따른 은행이 적용하는 연체금리 등 경제사정을 고려하여 대통령령으로 정하는 이율을 곱하여 산정한 지연이자(이하 “지연배상금”이라 한다)를 지급하여야 한다.
1. 통신판매업자가 재화를 공급한 경우에는 제1항 본문에 따라 재화를 반환받은 날
2. 통신판매업자가 용역 또는 디지털콘텐츠를 공급한 경우에는 제17조제1항 또는 제3항에 따라 청약철회등을 한 날
3. 통신판매업자가 재화등을 공급하지 아니한 경우에는 제17조제1항 또는 제3항에 따라 청약철회등을 한 날
③ 통신판매업자는 제1항 및 제2항에 따라 재화등의 대금을 환급할 때 소비자가 「여신전문금융업법」 제2조제3호에 따른 신용카드나 그 밖에 대통령령으로 정하는 결제수단으로 재화등의 대금을 지급한 경우에는 지체 없이 해당 결제수단을 제공한 사업자(이하 “결제업자”라 한다)에게 재화등의 대금 청구를 정지하거나 취소하도록 요청하여야 한다. 다만, 통신판매업자가 결제업자로부터 해당 재화등의 대금을 이미 받은 때에는 지체 없이 그 대금을 결제업자에게 환급하고, 그 사실을 소비자에게 알려야 한다.
④ 제3항 단서에 따라 통신판매업자로부터 재화등의 대금을 환급받은 결제업자는 그 환급받은 금액을 지체 없이 소비자에게 환급하거나 환급에 필요한 조치를 하여야 한다.
⑤ 제3항 단서에 해당하는 통신판매업자 중 환급을 지연하여 소비자가 대금을 결제하게 한 통신판매업자는 그 지연기간에 대한 지연배상금을 소비자에게 지급하여야 한다.
⑥ 소비자는 통신판매업자가 제3항 단서에도 불구하고 정당한 사유 없이 결제업자에게 대금을 환급하지 아니하는 경우에는 결제업자에게 그 통신판매업자에 대한 다른 채무와 통신판매업자로부터 환급받을 금액을 상계(相計)할 것을 요청할 수 있다. 이 경우 결제업자는 대통령령으로 정하는 바에 따라 그 통신판매업자에 대한 다른 채무와 상계할 수 있다.
⑦ 소비자는 결제업자가 제6항에 따른 상계를 정당한 사유 없이 게을리한 경우에는 결제업자에 대하여 대금의 결제를 거부할 수 있다. 이 경우 통신판매업자와 결제업자는 그 결제 거부를 이유로 그 소비자를 약정한 기일까지 채무를 변제하지 아니한 자로 처리하는 등 소비자에게 불이익을 주는 행위를 하여서는 아니 된다.
⑧ 제1항의 경우 통신판매업자는 이미 재화등이 일부 사용되거나 일부 소비된 경우에는 그 재화등의 일부 사용 또는 일부 소비에 의하여 소비자가 얻은 이익 또는 그 재화등의 공급에 든 비용에 상당하는 금액으로서 대통령령으로 정하는 범위의 금액을 소비자에게 청구할 수 있다.
⑨ 제17조제1항에 따른 청약철회등의 경우 공급받은 재화등의 반환에 필요한 비용은 소비자가 부담하며, 통신판매업자는 소비자에게 청약철회등을 이유로 위약금이나 손해배상을 청구할 수 없다.
⑩ 제17조제3항에 따른 청약철회등의 경우 재화등의 반환에 필요한 비용은 통신판매업자가 부담한다.
⑪ 통신판매업자, 재화등의 대금을 받은 자 또는 소비자와 통신판매에 관한 계약을 체결한 자가 동일인이 아닌 경우에 이들은 제17조제1항 및 제3항에 따른 청약철회등에 의한 제1항부터 제7항까지의 규정에 따른 재화등의 대금 환급과 관련한 의무의 이행에 대하여 연대하여 책임을 진다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1029561577', '2026-11-29'),
('COMMON', '법률', '전자금융거래법', '제38조제3항', '법률 제22048호', '2026-10-02', '③금융회사 또는 전자금융업자는 다음 각 호의 사항을 금융위원회가 정하는 방법에 따라 가맹점에 알려야 한다.
1. 가맹점수수료
2. 제2항의 규정에 따른 가맹점에 대한 책임
3. 제37조의 규정에 따른 가맹점의 준수사항', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lsJoLnkSeq=1032978497', '2026-11-29'),
('COMMON', '고시', '전자금융감독규정', '제57조', '금융위원회고시 제2026-29호', '2026-07-15', '제57조(수수료 및 준수사항 등의 고지방법) ① 법 제38조제3항 각 호의 사항은 다음 각 호의 방법 중 제1호의 방법을 포함한 둘 이상의 방법으로 가맹점에게 알려야 한다.
1. 가맹점에의 개별 통보
2. 전국적으로 보급되는 일간신문에의 공고
3. 해당 금융회사 또는 전자금융업자 영업장 및 인터넷 홈페이지에의 게시
② 금융회사 또는 전자금융업자는 다음 각 호의 경우 법 제38조제3항제1호의 가맹점수수료를 가맹점에 고지하여야 한다. 다만, 제2호의 경우 중 가맹점에게 불리하게 수수료 부과기준을 변경하는 경우에는 변경일 1월 전에 이를 가맹점에 고지하여야 한다.
1. 가맹점과 전자금융결제 서비스 계약을 체결하거나 갱신(영업대행인 등을 통해 계약을 체결하거나 갱신하는 경우를 포함한다)하는 경우
2. 제3항의 결제수수료 부과기준을 변경하는 경우
③ 제2항에 따라 가맹점수수료를 고지할 때에는 결제수수료를 구분하여 알려야 한다. 이 경우 결제수수료란 전자금융결제 서비스 제공의 대가로 가맹점으로부터 수취하는 수수료를 말한다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000282622', '2026-11-29'),
('COMMON', '고시', '전자금융감독규정', '제56조의9', '금융위원회고시 제2026-29호', '2026-10-01', '제56조의9(가맹점의 준수사항) 시행령 제22조의5제2호에서 "금융위원회가 정하여 고시하는 사항"이란 다음 각 호의 사항을 말한다.
1. 법 제2조제20호나목에 따른 대행 업무를 수행하는 가맹점과 계약체결 및 갱신 시 다음 각 목의 사항을 평가하고, 계약기간 중 다음 각 목의 사항을 분기별로 점검할 것.
가. 시행령 제4조의2 각 호의 자에 해당하는지 여부
나. 법 제42조제2항에 따른 경영지도기준 준수 현황
다. 자기자본 등 주요 재무현황
라. 정산자금 관리 현황
마. 최근 1년간 금융제재 및 불법거래 연루 이력 등
2. 제1호의 평가 또는 점검 결과에 따라 계약 미체결, 미연장, 계약 상대방에 대한 시정요구, 계약의 중도해지 등 필요한 조치를 취할 것
3. 제1호의 평가 또는 점검 결과에 관한 기록을 평가일 또는 점검일로부터 5년간 서면, 전산자료 등의 형태로 기록ㆍ유지할 것
4. 제1호 및 제2호에 관한 사항이 불합리하게 이루어지지 않도록 법 제2조제20호나목에 따른 대행 업무를 수행하는 가맹점과의 계약서에 세부 절차(제2호에 해당하는 조치를 취하기 전 사유 통보, 가맹점의 의견 청취 등)를 반영할 것', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000282622', '2026-11-29'),
('COMMON', '고시', '전자금융감독규정', '부칙 제1조부터 제3조까지', '금융위원회고시 제2026-29호', '2026-07-15', '제1조(시행일) 이 고시는 공포한 날부터 시행한다. 다만, 제56조의8 및 제56조의9의 개정규정은 2026년 10월 1일부터 시행한다.
제2조(가맹점 준수사항에 관한 특례) 이 규정 시행 당시 금융회사 또는 전자금융업자와의 계약에 따라 법 제2조제20호나목에 따른 대행업무를 수행하는 가맹점이 「전자상거래 등에서의 소비자보호에 관한 법률」에 따른 통신판매중개 등 다른 업무를 영위하는 과정에서 부수적으로 대가를 수수하고 정산을 대행하는 경우, 평가ㆍ점검 항목에 관하여는 제56조의9제1호 가목 및 나목을 적용하지 아니한다.
제3조(가맹점 평가ㆍ점검에 관한 특례) 제56조의9제1호의 개정규정에도 불구하고 이 규정 시행일부터 1년이 되는 날까지는 계약기간중 같은 호 각 목의 사항을 반기별로 점검하여야 한다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000282622', '2026-11-29'),
('COMMON', '법률', '소비자기본법', '제16조제3항', '법률 제21444호', '2026-09-11', '③제2항의 규정에 따른 소비자분쟁해결기준은 분쟁당사자 사이에 분쟁해결방법에 관한 별도의 의사표시가 없는 경우에 한하여 분쟁해결을 위한 합의 또는 권고의 기준이 된다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lsJoLnkSeq=1031519529', '2026-11-29'),
('PHM', '법률', '약사법', '제47조제8항', '법률 제21692호', '2026-11-27', '제47조(의약품등의 판매 질서) ⑧ 약국 개설자 또는 의료기관 개설자가 의약품공급자에게 의약품 거래 대금을 지급하는 경우에는 의약품을 수령한 날부터 6개월 이내에 대금을 지급하여야 한다. 다만, 약국 개설자 또는 의료기관 개설자가 의약품공급자에 대하여 거래상 우월적 지위에 있다고 인정되지 아니하는 경우로서 의약품 거래규모 등을 고려하여 보건복지부령으로 정하는 경우에는 그러하지 아니하다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1032074757', '2026-11-29'),
('PHM', '시행규칙', '약사법 시행규칙', '제44조제6항', '보건복지부령 제1210호', '2026-11-18', '⑥ 법 제47조제8항 단서에서 “보건복지부령으로 정하는 경우”란 의약품을 수령한 날이 속하는 연도의 전년도의 연간 의약품 총구매액이 30억원 미만인 경우를 말한다. 다만, 새로 사업을 시작하거나 휴업 등에 따라 연간 총구매액을 산출할 수 없는 경우에는 보건복지부장관이 정하는 바에 따라 분기별ㆍ월별 또는 일별 구매액을 기준으로 연간 총구매액을 환산하여 산출한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lspttninfSeq=116520', '2026-11-29'),
('AIR', '법률', '항공사업법', '제61조제1항', '법률 제21189호', '2026-06-03', '제61조(항공교통이용자 보호 등) ① 항공교통사업자는 영업개시 30일 전까지 국토교통부령으로 정하는 바에 따라 항공교통이용자를 다음 각 호의 어느 하나에 해당하는 피해로부터 보호하기 위한 피해구제 절차 및 처리계획(이하 “피해구제계획”이라 한다)을 수립하고 이를 이행하여야 한다. 다만, 제12조제1항 각 호의 어느 하나에 해당하는 사유로 인한 피해에 대하여 항공교통사업자가 불가항력적 피해임을 증명하고, 제8항에 따른 항공교통이용자 보호기준을 준수한 경우에는 그러하지 아니하다.
1. 항공교통사업자의 운송 불이행 및 지연
2. 위탁수화물의 분실ㆍ파손
3. 항공권 초과 판매
4. 취소 항공권의 대금환급 지연
5. 탑승위치, 항공편 등 관련 정보 미제공으로 인한 탑승 불가
6. 그 밖에 항공교통이용자를 보호하기 위하여 국토교통부령으로 정하는 사항', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1030918853', '2026-11-29'),
('TRV', '법률', '민법', '제674조의2', '법률 제21454호', '2026-03-17', '제674조의2(여행계약의 의의) 여행계약은 당사자 한쪽이 상대방에게 운송, 숙박, 관광 또는 그 밖의 여행 관련 용역을 결합하여 제공하기로 약정하고 상대방이 그 대금을 지급하기로 약정함으로써 효력이 생긴다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900158657', '2026-11-29'),
('TRV', '법률', '민법', '제674조의3', '법률 제21454호', '2026-03-17', '제674조의3(여행 개시 전의 계약 해제) 여행자는 여행을 시작하기 전에는 언제든지 계약을 해제할 수 있다. 다만, 여행자는 상대방에게 발생한 손해를 배상하여야 한다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900158657', '2026-11-29'),
('TRV', '법률', '민법', '제674조의5', '법률 제21454호', '2026-03-17', '제674조의5(대금의 지급시기) 여행자는 약정한 시기에 대금을 지급하여야 하며, 그 시기의 약정이 없으면 관습에 따르고, 관습이 없으면 여행의 종료 후 지체 없이 지급하여야 한다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900158657', '2026-11-29'),
('TRV', '법률', '민법', '제674조의6', '법률 제21454호', '2026-03-17', '제674조의6(여행주최자의 담보책임) ① 여행에 하자가 있는 경우에는 여행자는 여행주최자에게 하자의 시정 또는 대금의 감액을 청구할 수 있다. 다만, 그 시정에 지나치게 많은 비용이 들거나 그 밖에 시정을 합리적으로 기대할 수 없는 경우에는 시정을 청구할 수 없다.
② 제1항의 시정 청구는 상당한 기간을 정하여 하여야 한다. 다만, 즉시 시정할 필요가 있는 경우에는 그러하지 아니하다.
③ 여행자는 시정 청구, 감액 청구를 갈음하여 손해배상을 청구하거나 시정 청구, 감액 청구와 함께 손해배상을 청구할 수 있다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900158657', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제20조의3', '법률 제21312호', '2026-07-21', '제20조의3(통신판매의 중요한 일부 업무를 수행하는 통신판매중개업자의 책임) 통신판매에 관한 거래과정에서 다음 각 호의 업무를 수행하는 통신판매중개업자는 통신판매업자가 해당 각 호의 각 목에 따른 의무를 이행하지 아니하는 경우에는 이를 대신하여 이행하여야 한다. 이 경우 제7조 및 제8조의 “사업자”와 제13조제2항제5호 및 제14조제1항의 “통신판매업자”는 “통신판매중개업자”로 본다.
1. 통신판매중개업자가 청약의 접수를 받는 경우
가. 제13조제2항제5호에 따른 정보의 제공
나. 제14조제1항에 따른 청약의 확인
다. 그 밖에 소비자피해를 방지하기 위하여 필요한 사항으로서 대통령령으로 정하는 사항
2. 통신판매중개업자가 재화등의 대금을 지급받는 경우
가. 제7조에 따른 조작 실수 등의 방지
나. 제8조에 따른 전자적 대금지급의 신뢰 확보
다. 그 밖에 소비자피해를 방지하기 위하여 필요한 사항으로서 대통령령으로 정하는 사항', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1031806493', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제20조의2', '법률 제21312호', '2026-07-21', '제20조의2(통신판매중개자 및 통신판매중개의뢰자의 책임) ① 통신판매중개자는 제20조제1항의 고지를 하지 아니한 경우 통신판매중개의뢰자의 고의 또는 과실로 소비자에게 발생한 재산상 손해에 대하여 통신판매중개의뢰자와 연대하여 배상할 책임을 진다.
② 통신판매중개자는 제20조제2항에 따라 소비자에게 신원정보를 제공하지 아니하거나 제공한 신원정보가 사실과 달라 소비자에게 발생한 재산상 손해에 대하여 통신판매중개의뢰자와 연대하여 배상할 책임을 진다. 다만, 소비자에게 피해가 가지 아니하도록 상당한 주의를 기울인 경우에는 그러하지 아니하다.
③ 제20조제1항에 따른 고지에도 불구하고 통신판매업자인 통신판매중개자는 제12조부터 제15조까지, 제17조 및 제18조에 따른 통신판매업자의 책임을 면하지 못한다. 다만, 통신판매업자의 의뢰를 받아 통신판매를 중개하는 경우 통신판매중개의뢰자가 책임을 지는 것으로 약정하여 소비자에게 고지한 부분에 대하여는 통신판매중개의뢰자가 책임을 진다.
④ 통신판매중개의뢰자(사업자의 경우에 한정한다)는 통신판매중개자의 고의 또는 과실로 소비자에게 발생한 재산상 손해에 대하여 통신판매중개자의 행위라는 이유로 면책되지 아니한다. 다만, 소비자에게 피해가 가지 아니하도록 상당한 주의를 기울인 경우에는 그러하지 아니하다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029561309', '2026-11-29'),
('TRV', '법률', '민법', '제674조의7', '법률 제21454호', '2026-03-17', '제674조의7(여행주최자의 담보책임과 여행자의 해지권) ① 여행자는 여행에 중대한 하자가 있는 경우에 그 시정이 이루어지지 아니하거나 계약의 내용에 따른 이행을 기대할 수 없는 경우에는 계약을 해지할 수 있다.
② 계약이 해지된 경우에는 여행주최자는 대금청구권을 상실한다. 다만, 여행자가 실행된 여행으로 이익을 얻은 경우에는 그 이익을 여행주최자에게 상환하여야 한다.
③ 여행주최자는 계약의 해지로 인하여 필요하게 된 조치를 할 의무를 지며, 계약상 귀환운송 의무가 있으면 여행자를 귀환운송하여야 한다. 이 경우 상당한 이유가 있는 때에는 여행주최자는 여행자에게 그 비용의 일부를 청구할 수 있다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1026989901', '2026-11-29'),
('TRV', '법률', '민법', '제674조의8', '법률 제21454호', '2026-03-17', '제674조의8(담보책임의 존속기간) 제674조의6과 제674조의7에 따른 권리는 여행 기간 중에도 행사할 수 있으며, 계약에서 정한 여행 종료일부터 6개월 내에 행사하여야 한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1026989901', '2026-11-29'),
('TRV', '법률', '민법', '제674조의4', '법률 제21454호', '2026-03-17', '제674조의4(부득이한 사유로 인한 계약 해지) ① 부득이한 사유가 있는 경우에는 각 당사자는 계약을 해지할 수 있다. 다만, 그 사유가 당사자 한쪽의 과실로 인하여 생긴 경우에는 상대방에게 손해를 배상하여야 한다.
② 제1항에 따라 계약이 해지된 경우에도 계약상 귀환운송(歸還運送) 의무가 있는 여행주최자는 여행자를 귀환운송할 의무가 있다.
③ 제1항의 해지로 인하여 발생하는 추가 비용은 그 해지 사유가 어느 당사자의 사정에 속하는 경우에는 그 당사자가 부담하고, 누구의 사정에도 속하지 아니하는 경우에는 각 당사자가 절반씩 부담한다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900158657', '2026-11-29'),
('COMMON', '법률', '약관의 규제에 관한 법률', '제9조', '법률 제20239호', '2024-08-07', '제9조(계약의 해제ㆍ해지) 계약의 해제ㆍ해지에 관하여 정하고 있는 약관의 내용 중 다음 각 호의 어느 하나에 해당되는 내용을 정하고 있는 조항은 무효로 한다.
1. 법률에 따른 고객의 해제권 또는 해지권을 배제하거나 그 행사를 제한하는 조항
2. 사업자에게 법률에서 규정하고 있지 아니하는 해제권 또는 해지권을 부여하여 고객에게 부당하게 불이익을 줄 우려가 있는 조항
3. 법률에 따른 사업자의 해제권 또는 해지권의 행사 요건을 완화하여 고객에게 부당하게 불이익을 줄 우려가 있는 조항
4. 계약의 해제 또는 해지로 인한 원상회복의무를 상당한 이유 없이 고객에게 과중하게 부담시키거나 고객의 원상회복 청구권을 부당하게 포기하도록 하는 조항
5. 계약의 해제 또는 해지로 인한 사업자의 원상회복의무나 손해배상의무를 부당하게 경감하는 조항
6. 계속적인 채권관계의 발생을 목적으로 하는 계약에서 그 존속기간을 부당하게 단기 또는 장기로 하거나 묵시적인 기간의 연장 또는 갱신이 가능하도록 정하여 고객에게 부당하게 불이익을 줄 우려가 있는 조항', 'https://www.law.go.kr/LSW/lsLinkProc.do?chrClsCd=010202&datClsCd=010102&joNo=000900000&lsNm=%EC%95%BD%EA%B4%80%EC%9D%98+%EA%B7%9C%EC%A0%9C%EC%97%90+%EA%B4%80%ED%95%9C+%EB%B2%95%EB%A5%A0&mode=10&print=print', '2026-11-29'),
('AIR', '고시', '항공교통이용자 보호기준', '제2조(정의)', '국토교통부고시 제2026-116호', '2026-03-18', '제2조(정의) 이 기준에서 사용하는 용어의 뜻은 다음과 같다.
1. "항공운송사업자등"이란 항공운송사업자 및 외국인 국제항공운송사업자를 말한다.
2. "초과판매로 인한 탑승거부"란 항공교통이용자가 확약된 항공권을 구매하였으나, 항공운송사업자등의 초과판매로 인하여 항공교통이용자가 탑승 불가능한 상황을 말한다.
3. "수하물"이란 항공교통이용자가 여행과 관련하여 착용 또는 사용하거나 안락 또는 편의를 위하여 필요한 물품, 용품 및 기타 휴대품을 의미하며, 별도로 명시되어 있지 않는 한 위탁수하물 및 휴대수하물 모두를 의미한다.
가. "위탁수하물"이란 항공교통이용자가 유효한 항공권과 함께 제출한 물품에 대해 항공운송사업자등이 접수하고 수하물표를 발행한 수하물을 말한다.
나. "휴대수하물"이란 위탁수하물 이외의 수하물을 말한다.
다. "수하물표"란 수하물의 식별과 운송을 위하여 발행된 증표이다.
4. "협약"이란 1929년 10월 12일 바르샤바에서 체결된 "국제항공에 있어서의 일부 규칙의 통일에 관한 협약(이하 바르샤바 협약)", 1955년 9월 28일 헤이그에서 개정된 협약(이하 개정 바르샤바 협약) 또는 1999년 5월 28일 몬트리올에서 개정된 "국제항공운송에 있어서의 일부 규칙 통일에 관한 협약(이하 몬트리올 협약) 중 헌법 제6조에 의하여 체결 공포되어 국내법과 같은 효력을 지니고 있는 것을 말한다.
5. "이동지역에서의 지연"이란 항공교통이용자가 항공기를 탑승한 상태에서 항공기가 이륙 전 또는 착륙 후 대한민국에 위치한 이동지역 내에 머물러 있는 상태를 말한다. 이 경우 지연시간은 이륙을 위하여 항공기 문이 닫힌 후 이륙 전까지 또는 항공기 착륙후 하기(下機)를 위하여 항공기 문이 열릴 때까지를 말한다.
가. "이동지역"이란 공항의 일부분으로서 항공기의 이륙ㆍ착륙 및 지상이동을 위해 사용되는 기동지역, 계류장 및 지원시설로 구성되는 지역을 말한다.
나. "기동지역"이란 항공기의 이륙ㆍ착륙 및 지상주행을 위하여 사용되는 공항의 일부분으로서 이동지역 중 계류장과 지원시설을 제외한 지역을 말한다.
다. "계류장"이란 공항 내에서 여객 승하기, 화물ㆍ우편물의 적재 및 적하, 급유, 주기, 제빙ㆍ방빙 또는 정비 등의 목적으로 항공기가 이용할 수 있도록 설정된 지역을 말한다.
라. "지원시설"이란 기동지역, 계류장 외의 지역으로서 차량, 건설기계 및 장비(이하 "차량등"이라 한다), 사람이 이용할 수 있도록 설정된 도로 등을 말한다.
6. "공동운항"이란 2개 이상의 항공운송사업자등이 같은 항공기의 좌석을 공유하는 형태로서 취항하지 않는 노선에 운항하는 효과를 주는 등 항공운송사업자등간 영업협력의 일환을 말한다.
7. "전자상거래"란 「전자상거래 등에서의 소비자보호에 관한 법률」 제2조제1호에 따라 전자거래의 방법으로 상행위를 하는 것을 말한다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000275630', '2026-11-29'),
('AIR', '고시', '항공교통이용자 보호기준', '제3조(적용범위)', '국토교통부고시 제2026-116호', '2026-03-18', '제3조(적용범위) 이 기준은 「항공사업법」에 따른 항공운송사업자, 외국인 국제항공운송사업자, 항공운송총대리점업자, 여행업자 및 공항운영자에 적용한다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000275630', '2026-11-29'),
('AIR', '고시', '항공교통이용자 보호기준', '제4조(초과판매로 인한 탑승거부 발생 시 조치)', '국토교통부고시 제2026-116호', '2026-03-18', '제4조(초과판매로 인한 탑승거부 발생 시 조치) ① 항공운송사업자등은 대한민국에 위치한 공항에서 출발하는 항공편에 초과판매로 인한 탑승거부 발생이 예상되는 경우, 자발적 탑승유예자를 찾아 비자발적 탑승불가를 최소화하고, 이후에도 발생되는 탑승불가자에게는 「소비자분쟁해결기준」 [별표2] 품목별 해결기준 중 항공(국내여객 및 국제여객) 운송 불이행에 따른 해결기준을 설명하고, 보상기준 금액의 최고한도를 배상하여야 한다.
② 항공운송사업자등이 제1항에 따른 규정보다 높은 수준으로 합의하거나 배상한 경우에 본 조는 적용되지 않는다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000275630', '2026-11-29'),
('AIR', '고시', '항공교통이용자 보호기준', '제6조(항공권 취소ㆍ환불 또는 변경 안내)', '국토교통부고시 제2026-116호', '2026-03-18', '제6조(항공권 취소ㆍ환불 또는 변경 안내) ① 항공운송사업자등, 항공운송총대리점업자 및 여행업자는 전자상거래로 항공권을 판매하는 경우 계약체결 전에 항공교통이용자에게 항공권의 유효기간, 항공권 취소ㆍ환불 또는 변경에 소요되는 비용, 비용의 면제조건, 항공권 취소ㆍ환불 또는 변경 가능기간 및 미탑승시 환불 정보 등(이하 "취소ㆍ환불관련 거래조건"이라 한다)을 제공하여야 한다. 이 경우, 항공교통이용자가 쉽게 식별할 수 있도록 글자크기ㆍ형태 또는 색상 등을 차별되게 강조하여야 하며, 별도의 연결페이지에서만 취소ㆍ환불 관련 거래조건을 확인할 수 있어서는 아니 된다.
② 항공운송사업자등, 항공운송총대리점업자 및 여행업자는 전자상거래 이외의 방법(대리점ㆍ영업소 등에서의 판매 등)으로 항공권을 판매하는 경우 계약체결 전에 취소ㆍ환불 관련 거래조건을 제공하여야 한다.
③ 항공운송사업자등은 항공교통이용자가 구매한 항공권의 탑승일이 경과했으나 항공권을 사용하지 않아 유효기간이 남아있는 경우에는 별표 1의 양식을 참고하여 항공권의 변경ㆍ환불 가능 여부 등을 알 수 있도록 휴대전화에 의한 문자전송, 전자메일 또는 이에 상당하는 방법으로 취소ㆍ환불 관련 거래조건을 유효기간 도래 전에 최소 1회 이상 안내(항공교통이용자의 연락처를 알고 있는 경우에 한정한다)해야 한다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000275630', '2026-11-29'),
('AIR', '고시', '항공교통이용자 보호기준', '제8조(항공권 판매 후 변경 시 조치)', '국토교통부고시 제2026-116호', '2026-03-18', '제8조(항공권 판매 후 변경 시 조치) ① 항공운송사업자등은 대한민국에서 출발하는 항공권 판매 당시 예정된 운항계획과 다른 내용으로 정부에 사업계획 변경 인가를 요청하거나, 정부의 사업계획 불인가로 예정된 운항계획대로 운항하지 못할 경우 항공권을 예약ㆍ구매한 사람에 대한 조치계획(대체편 제공, 취소ㆍ환불 등)을 수립하여 국토교통부장관 또는 지방항공청장에게 제출하여야 한다.
② 항공운송사업자등, 항공운송총대리점업자 및 여행업자는 대한민국에서 출발하는 항공권을 판매한 이후 사업계획 변경, 정부의 사업계획 불인가, 지연(30분 이상), 결항 등으로 인하여 항공권 판매 당시 예정된 운항계획대로 운항하지 못할 경우에 이 사실을 알게된 후 지체없이 휴대전화에 의한 문자전송, 전자메일, 전화, 우편 또는 이에 상당하는 방법으로 항공교통이용자에게 변경내용을 안내하여야 한다. 다만, 항공교통이용자의 연락처 정보를 알고 있는 경우에 한하며, 출발시간 임박시점(국내선 30분, 국제선 1시간 이내)에서는 공항내 안내로 갈음할 수 있다. 이 경우, 안내방법의 예시는 별표2와 같다.
③ 제2항에도 불구하고 정기적 사업계획 변경에 따라 운항계획 변경이 있는 경우에는 변경 후 7일 이내에 항공교통이용자에게 변경내용을 안내하여야 한다.
④ 항공운송사업자등은 제2항에 따른 변경내용을 지체없이 인터넷 홈페이지에 게시하여야 한다. 다만, 당일 변경은 예외로 할 수 있다.
⑤ 항공운송사업자등, 항공운송총대리점업자 및 여행업자는 항공권 판매 후 운항계획 변경 발생사항에 대한 항공교통이용자 고지 계획을 사전적으로 수립하여야 한다.', 'https://www.law.go.kr/LSW/admRulLsInfoR.do?admRulSeq=2100000275630', '2026-11-29'),
('ACC', '고시', '소비자분쟁해결기준', '별표 2 숙박업 성수기·비수기·천재지변', '공정거래위원회고시 제2025-14호', '2025-12-18', '8. 숙박·여행·골프장 관련
<①숙박업(1개 업종)>

[1) 성수기(하 7.15~8.24, 동 12.20~2.20) 주중]
- 소비자의 책임있는 사유로 인한 계약해제
  · 계약 후 24시간 이내 취소 또는 사용예정일 10일 전까지 취소 → 계약금 환급
  · 사용예정일 7일 전까지 취소 → 총요금의 10% 공제후 환급
  · 사용예정일 5일 전까지 취소 → 총요금의 30% 공제후 환급
  · 사용예정일 3일 전까지 취소 → 총요금의 50% 공제후 환급
  · 사용예정일 1일 전까지 또는 사용예정일 당일 취소 → 총요금의 80% 공제후 환급
- 사업자의 귀책사유로 인한 계약해제
  · 사용예정일 10일 전까지 취소 → 계약금 환급
  · 사용예정일 7일 전까지 취소 → 계약금 환급 및 총요금의 10% 배상
  · 사용예정일 5일 전까지 취소 → 계약금 환급 및 총요금의 30% 배상
  · 사용예정일 3일 전까지 취소 → 계약금 환급 및 총요금의 50% 배상
  · 사용예정일 1일 전까지 또는 사용예정일 당일 취소 → 손해배상

[2) 성수기(하 7.15~8.24, 동 12.20~2.20) 주말]
- 소비자의 책임 있는 사유로 인한 계약해제
  · 계약 후 24시간 이내 취소 또는 사용예정일 10일 전까지 취소 → 계약금 환급
  · 사용예정일 7일 전까지 취소 → 총요금의 20% 공제후 환급
  · 사용예정일 5일 전까지 취소 → 총요금의 40% 공제후 환급
  · 사용예정일 3일 전까지 취소 → 총요금의 60% 공제후 환급
  · 사용예정일 1일 전까지 또는 사용예정일 당일 취소 → 총요금의 90% 공제후 환급
- 사업자의 책임 있는 사유로 인한 계약해제
  · 사용예정일 10일 전까지 취소 → 계약금 환급
  · 사용예정일 7일 전까지 취소 → 계약금 환급 및 총요금의 20% 배상
  · 사용예정일 5일 전까지 취소 → 계약금 환급 및 총요금의 40% 배상
  · 사용예정일 3일 전까지 취소 → 계약금 환급 및 총요금의 60% 배상
  · 사용예정일 1일 전까지 또는 사용예정일 당일 취소 → 손해배상

[비고]
- 성수기는 사업자가 약관에 표시한 기간을 적용하되 약관에 관련 내용이 없는 경우에는 해당기간을 적용함.
  · 여름시즌: 7.15~8.24
  · 겨울시즌：12.20~2.20
- 주말：금요일ㆍ토요일 숙박, 공휴일 전일 숙박
- 소비자가 사용당일 사용예정시간까지 통보가 없는 경우에는 사용당일 취소로 봄.
- 다만, 계약 후 24시간 이내와 사용예정일이 겹칠 경우, 계약취소 가능시간은 사용예정일 0시 전까지로 한정함

[3) 비수기 주중]
- 소비자의 귀책사유로 인한 계약해제
  · 사용예정일 2일 전까지 취소 → 계약금 환급
  · 사용예정일 1일 전까지 취소 → 총요금의 10% 공제 후 환급
  · 사용예정일 당일 취소 또는 연락 없이 불참 → 총요금의 20% 공제 후 환급
- 사업자의 귀책사유로 인한 계약해제
  · 사용예정일 2일 전까지 취소 → 계약금 환급
  · 사용예정일 1일 전까지 취소 → 계약금 환급 및 총요금의 10% 배상
  · 사용예정일 당일 취소 → 계약금 환급 및 총요금의 20% 배상

[4) 비수기 주말]
- 소비자의 책임 있는 사유로 인한 계약해제
  · 사용예정일 2일 전까지 취소 → 계약금 환급
  · 사용예정일 1일 전까지 취소 → 총요금의 20% 공제 후 환급
  · 사용예정일 당일 취소 또는 연락 없이 불참 → 총요금의 30% 공제 후 환급
- 사업자의 책임 있는 사유로 인한 계약해제
  · 사용예정일 2일 전까지 취소 → 계약금 환급
  · 사용예정일 1일 전까지 취소 → 계약금 환급 및 총요금의 20% 배상
  · 사용예정일 당일 취소 → 계약금 환급 및 총요금의 30% 배상

[5) 기후변화 및 천재지변으로 소비자의 숙박지역 이동 또는 숙박업소 이용이 불가하여 숙박 당일 계약 취소]
- 이동수단(항공기 등)의 이용이 불가한 경우 → 계약금 환급
- 이용이 불가한 경우 → 계약금 환급
[비고]
- 기후변화 또는 천재지변은 ①기상청이 강풍ㆍ풍랑ㆍ호우ㆍ대설ㆍ폭풍해일ㆍ지진해일ㆍ태풍ㆍ화산주의보 또는 경보(지진포함)를 발령한 경우, ②중앙행정기관 또는 지방자치단체에 의해 주의보나 경보가 발령되었고, 그에 따라 차량 이동 등이 통제되어 해당 숙박지역으로 이동하거나 숙박업소를 이용하는 것이 사실상 불가능한 경우로 한정됨
- ‘숙박지역 이동 또는 숙박업소 이용이 불가한 경우’는 숙박지역은 물론 소비자가 출발지로부터 숙박지역까지 이동하는 경로에 기후변화 또는 천재지변이 발생한 경우를 포함함

[6) 거짓, 과장 또는 기만적인 표시·광고를 한 경우]
→ 계약금 환급', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=76', '2026-11-29'),
('ACC', '고시', '소비자분쟁해결기준', '별표 2 숙박업 감염병', '공정거래위원회고시 제2025-14호', '2025-12-18', '숙박업

[7) 1급감염병 발생으로 사업자 또는 이용자가 계약내용 변경 또는 계약해제를 요청한 경우]
[분쟁 유형]
- 숙박시설에 시설폐쇄·시설운영중단 등 행정명령이 발령되어 계약을 이행할 수 없는 경우, 계약체결 이후 숙박지역 또는 이용자의 거주(출발)지역이 특별재난지역으로 선포되어 계약을 이행할 수 없는 경우, 이동수단(항공기 등) 이용이 불가능하여 계약을 이행할 수 없는 경우, 계약체결 이후 필수 사회·경제활동 이외의 활동이 사실상 제한(사회적 거리두기 3단계 및 이에 준하는 조치)되어 계약을 이행할 수 없는 경우
[해결 기준]
  · 계약내용 변경 시 → 위약금 없이 계약내용 변경
  · 계약해제 시 → 위약금 없이 계약금 환급

[분쟁 유형]
- 계약체결 이후 숙박지역에 재난사태가 선포되어 계약을 이행하기 상당히 어려운 경우, 계약체결 이후 숙박지역에 감염병 위기경보 심각단계가 발령되고 정부의 여행 취소ㆍ연기 및 이동자제 권고(사회적 거리두기 2단계 및 2.5단계 조치) 등으로 계약을 이행하기 상당히 어려운 경우
[해결 기준]
  · 계약내용 변경 시 → 위약금 없이 계약내용 변경
  · 계약해제 시 → 위약금 50% 감경

[비고]
- 「감염병의예방및관리에관한법률」상 1급감염병을 의미함
- 계약내용 변경：숙박예정일 연기 등 계약내용 변경에 대해 당사자 간에 합의가 이루어진 것을 말함
- 사업자는 이미 지급받은 숙박요금(계약금 포함) 등에서 위약금 감경 후 잔액을 이용자에게 환급함', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=78', '2026-11-29'),
('ACC', '고시', '소비자분쟁해결기준', '별표 2 휴양콘도미니엄업', '공정거래위원회고시 제2025-14호', '2025-12-18', '②휴양콘도미니엄업(1개 업종)>

[1) 제공된 용역이 계약내용과 다른 경우]
→ 계약해제

[2) 이용예정일 경과 후 공사 완공으로 인한 이용지연]
→ 이용 예정일로부터 실 이용 가능일까지의 지연일수에 해당하는 지연보상금 배상
[비고]
- 지연보상금=(계약금+중도금)×지체이율×(이용지체일수÷365)

[3) 부당한 이용료 징수]
→ 차액 환급', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=79', '2026-11-29'),
('AIR', '고시', '소비자분쟁해결기준', '별표 2 항공 국내여객', '공정거래위원회고시 제2025-14호', '2025-12-18', '항공(국내 여객)

[1) 위탁수하물의 분실‧파손･지연]
→ 손해배상(항공운송 약관에 의거 배상 또는 국제항공운송에 있어서의 일부 규칙 통일에 관한 협약 및 상법에 따른다.)
[비고]
- 수하물가격신고 후 종가요금을 지급한 경우 신고가격으로 배상함.

[2) 운송 불이행(Overbooking, No-Record 등).]
다만, 국토교통부에서 정하고 있는 항공기 점검을 하였거나 기상사정, 공항사정, 항공기 접속관계, 안전운항을 위한 예견하지 못한 조치 등을 증명한 경우에는 제외
→ 체재필요 시 적정 숙식비등 경비부담

[운송 불이행의 주요 면책사유의 구체적인 개념은 다음과 같음]
- 국토교통부에서 정하고 있는 항공기 점검이란 국토교통부가 인가한 항공기 정비에 관한 정비기준을 말함
- 기상사정이란 항공기가 운행할 수 없는 악천후 등의 기상상태를 말함
- 공항사정이란 공항시설등의 문제로 인하여 항공사업자가 소비자에 대한 운송서비스를 제공하지 못하는 것을 말함
- 항공기 접속관계란 전편 항공편의 지연 및 결항이 다음 연결편에 영향을 미치는 것을 말함
- 안전운항을 위한 예견하지 못한 조치란 항공운송사업자가 채무불이행을 방지기 위하여 합리적으로 요구되는 조치를 하는 것이 불가능한 상태에서 이루어진 조치를 말함

- 대체편이 제공된 경우
  · 1시간 이후 ~ 3시간 이내 대체편 제공 시 → 불이행된 해당구간 운임의 20% 배상
  · 3시간 이후 대체편 제공 시 → 불이행된 해당구간 운임의 30% 배상
- 대체편을 제공하지 못한 경우 → 불이행된 해당구간 운임환급 및 해당 구간 항공권 또는 교환권 제공
[비고]
- 목적지 도착 기준
- 대체편은 12시간 이내 제공된 경우를 말함.(타 항공사 포함)
- “운임”은 소비자(항공교통이용자)가 구입한 소매가격(구입가)을 말하며, 이때 유류할증료, 공항이용료, 기타 수수료 등은 제외한 금액을 말함

[3) 운송지연.]
다만, 국토교통부에서 정하고 있는 항공기점검을 하였거나 기상사정, 공항사정, 항공기 접속관계, 안정운항을 위한 예견하지 못한 조치 등을 증명한 경우에는 제외
→ 체제필요 시 적정 숙식비 등 경비부담
- 1시간 이상 ~ 2시간 이내 운송지연 → 지연된 해당구간 운임의 10% 배상
- 2시간 이상 ~ 3시간 이내 운송지연 → 지연된 해당구간 운임의 20% 배상
- 3시간 이상 운송지연 → 지연된 해당구간 운임의 30% 배상
[비고]
- 목적지 도착 기준

[4) 항공권 미사용 시 환급 조건]
- 여객사정으로 항공권 유효기간 만료 전 (또는 약관에서 별도로 정한 기간 이내) 환급 요구 시
  · 항공권 전부 미사용 시 → 항공권 구입금액에서 취소수수료를 공제한 차액 환급
  · 항공권 일부 사용 시 → 항공권 구입금액에서 사용구간 적용운임 및 취소수수료를 공제한 차액 환급
[비고]
- 취소시한 이내에 예약을 취소하지 않은 경우 위약금을 공제함.

[5) 항공권 분실 시 환급조건]
- 대체항공권을 구입하지 않은 경우
  · 전부 미사용 분실항공권 → 지급운임 전액 환급
  · 일부사용 분실항공권 → 탑승구간 적용운임 공제 후 환급
- 대체항공권을 구입한 경우 → 대체항공권 구입금액 환급
[비고]
- 분실항공권 환급은 항공운송약관에서 정한 기간 이내에 분실신고 및 본인 또는 타인에 의해 미사용 또는 미환급 확인 및 추후 이중사용 발생 시 배상동의 후 환급함.
- 분실항공권과 동일한 항공사 및 동일구간 이용조건

[6) 1급감염병 발생으로 항공사 또는 여객이 계약내용 변경 또는 계약해제를 요청한 경우]
[분쟁 유형]
- 항공운항이 중단되어 계약을 이행할 수 없는 경우, 계약체결 이후 도착예정지역이나 여행자의 거주(출발)지역이 특별재난지역으로 선포되어 계약을 이행할 수 없는 경우, 계약체결 이후 필수 사회·경제활동 이외의 활동이 사실상 제한(사회적 거리두기 3단계 및 이에 준하는 조치)되어 계약을 이행할 수 없는 경우
[해결 기준]
  · 계약내용 변경 시 → 변경수수료 없이 계약내용 변경
  · 계약해제 시 → 취소수수료 없이 항공운임 전액 환급
[분쟁 유형]
- 계약체결 이후 도착예정지역에 재난사태가 선포되어 계약을 이행하기 상당히 어려운 경우, 계약체결 이후 도착예정지역에 위기경보 심각단계가 발령되고 정부의 여행 취소·연기 및 이동자제 권고(사회적 거리두기 2단계 및 2.5단계 조치) 등으로 계약을 이행하기 상당히 어려운 경우
[해결 기준]
  · 계약내용 변경 시 → 변경수수료 없이 계약내용 변경
  · 계약해제 시 → 취소수수료의 50% 감경
[비고]
- 「감염병의예방및관리에관한법률」상의 1급감염병을 의미함
- 계약내용 변경이란, 여행일정 변경 등 계약내용 변경에 대해 당사자 간에 합의가 이루어진 것을 말함
- 항공운임에서 취소수수료의 50% 공제 후 환급함', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=88', '2026-11-29'),
('AIR', '고시', '소비자분쟁해결기준', '별표 2 항공 국제여객', '공정거래위원회고시 제2025-14호', '2025-12-18', '항공(국제 여객)

[1) 위탁수하물의 분실･파손･지연 등]
→ 손해배상(항공운송약관에 의거 배상 또는 국제항공운송에 있어서의 일부 규칙 통일에 관한 협약 및 상법에 따른다.)
[비고]
- 수하물가격 신고 후 종가요금을 지급한 경우 신고가격으로 배상함.

[2) 항공권 미사용 시 환급조건]
- 여객사정으로 항공권 유효기간 만료 전(또는 약관에서 별도로 정한 기간 이내) 환급 요구 시
  · 항공권 전부 미사용 시 → 항공권 구입금액에서 취소수수료를 공제한 차액환급
  · 항공권 일부 미사용 시 → 항공권 구입금액에서 사용구간 적용운임 및 취소수수료를 공제한 차액환급
[비고]
- 취소시한 이내에 예약취소하지 않은 경우 취소수수료 공제, 적용 서비스요금 및 통신비 소요 시 통신비를 운임에서 공제함.

[3) 항공권 분실 시의 환급조건]
- 대체항공권을 구입하지 않은 경우
  · 전부 미사용 분실항공권 → 지급운임 전액 환급
  · 일부사용 분실항공권 → 탑승구간 적용운임 공제 후 환급
- 대체항공권(동일구간)을 구입한 경우 → 대체항공권 구입금액 환급
- 분실항공권 재발행 → 탑승 구간을 제외한 미사용 구간 항공권 발행
[비고]
- 분실항공권 환급은 항공운임약관에서 정한 기간 이내에 분실신고 및 본인 또는 타인에 의해 미사용 또는 미환급 확인 및 추후 이중사용 발생 시 배상동의 후 환급함.
- 분실항공권과 동일한 항공사, 구간 및 등급 이용조건
- 본인 또는 타인에 의해 이중사용 발생 시 배상동의 및 적용서비스요금(재발행수수료) 여객부담조건

[4) 운송 불이행(Overbooking, No-Record 등).]
다만, 국토교통부에서 정하고 있는 항공기점검을 하였거나 기상사정, 공항사정, 항공기 접속관계, 안정운항을 위한 예견하지 못한 조치 등을 증명한 경우에는 제외
→ 체재필요 시 적정숙식비등 경비부담
① 대체편이 제공된 경우
- 운항시간 4시간 이내
  · 2시간 이후 ~ 4시간 이내 대체편 제공 시 → USD 200 배상
  · 4시간 초과 대체편 제공 시 → USD 400 배상
- 운항시간 4시간 초과
  · 2시간 이후 ~ 4시간 이내 대체편 제공 시 → USD 300 배상
  · 4시간 초과 대체편 제공 시 → USD 600 배상
② 대체편을 제공하지 못한 경우 → 불이행된 해당구간 운임환급 및 USD 600 배상
  [비고] 목적지 도착기준
③ 대체편 제공을 여객이 거부한 경우 → 불이행된 해당구간 운임 환급 및 ①의 규정에 준하여 최초 대체편 제공가능시기를 산정하여 배상
[비고]
- 목적지 도착 기준
- 각 항공사에서 정하고 있는 탑승수속 마감시간 이후 도착자는 제외
- 보상기준 금액은 최고한도임(체제필요시 적정숙식비 등 경비 포함)
- 운항시간 4시간을 운항거리 3,500㎞와 동일하게 적용함.

[5) 운송지연.]
다만, 국토교통부에서 정하고 있는 항공기점검을 하였거나 기상사정, 공항사정, 항공기 접속관계, 안정운항을 위한 예견하지 못한 조치 등을 증명한 경우에는 제외
→ 체재필요 시 적정 숙식비 등 경비부담
- 2시간 이상∼4시간 이내 운송지연 → 지연된 해당 구간 운임의 10% 배상
- 4시간 이상∼12시간 이내 운송지연 → 지연된 해당 구간 운임의 20% 배상
- 12시간 초과 운송지연 → 지연된 해당 구간 운임의 30% 배상

[6) 감염병 발생으로 항공사 또는 여객이 계약내용 변경 또는 계약해제를 요청한 경우]
[분쟁 유형]
- 외국정부가 우리 국민에 대해 입국금지ㆍ격리조치 및 이에 준하는 명령을 발령하여 계약을 이행할 수 없는 경우, 계약체결 이후 외교부가 도착예정지역ㆍ국가에 여행경보 3단계(철수권고)·4단계(여행금지)를 발령하여 계약을 이행할 수 없는 경우, 항공운항이 중단되어 계약을 이행할 수 없는 경우
[해결 기준]
  · 계약내용 변경 시 → 변경수수료 없이 계약내용 변경
  · 계약해제 시 → 취소수수료 없이 항공운임 전액 환급
[비고]
- 계약내용 변경이란, 여행일정 변경 등 계약내용 변경에 대해 당사자 간에 합의가 이루어진 것을 말함
[분쟁 유형]
- 계약체결 이후 외교부가 도착예정지역·국가에 특별여행주의보를 발령하거나 세계보건기구(WHO)가 감염병 경보 6단계(세계적 대유행, 팬데믹)·5단계를 선언하여 계약을 이행하기 상당히 어려운 경우
[해결 기준]
  · 계약내용 변경 시 → 변경수수료 없이 계약내용 변경
  · 계약해제 시 → 취소수수료의 50% 감경
[비고]
- 세계보건기구(WHO)가 감염병 경보 5단계를 선언한 경우는 감염병이 발생한 해당지역에 한함
- 항공운임에서 취소수수료의 50% 공제 후 환급함', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=90', '2026-11-29'),
('TRV', '고시', '소비자분쟁해결기준', '별표 2 국내여행', '공정거래위원회고시 제2025-14호', '2025-12-18', '③ 국내 여행

[1) 여행취소로 인한 피해]
- 여행사의 귀책사유로 여행사가 취소하는 경우
  <당일여행인 경우>
  · 여행개시 3일전까지 통보 시 → 계약금 환급
  · 여행개시 2일전까지 통보 시 → 계약금 환급 및 요금의 10% 배상
  · 여행개시 1일전까지 통보 시 → 계약금 환급 및 요금의 20% 배상
  · 여행당일 통보 및 통보가 없는 경우 → 계약금 환급 및 요금의 30% 배상
  <숙박여행인 경우>
  · 여행개시 5일전까지 통보 시 → 계약금 환급
  · 여행개시 2일전까지 통보 시 → 계약금 환급 및 요금의 10% 배상
  · 여행개시 1일전까지 통보 시 → 계약금 환급 및 요금의 20% 배상
  · 여행당일 통보 및 통보가 없는 경우 → 계약금 환급 및 요금의 30% 배상

- 여행자의 귀책사유로 여행자가 취소하는 경우
  <당일여행인 경우>
  · 여행개시 3일전까지 통보 시 → 전액 환급
  · 여행개시 2일전까지 통보 시 → 요금의 10% 배상
  · 여행개시 1일전까지 통보 시 → 요금의 20% 배상
  · 여행개시 당일 취소하거나 연락 없이 불참할 경우 → 요금의 30% 배상
  <숙박여행인 경우>
  · 여행개시 5일전까지 통보 시 → 전액 환급
  · 여행개시 2일전까지 통보 시 → 요금의 10% 배상
  · 여행개시 1일전까지 통보 시 → 요금의 20% 배상
  · 여행개시 당일 취소하거나 연락 없이 불참할 경우 → 요금의 30% 배상

- 여행사의 계약조건 위반으로 여행자가 여행계약을 해지하는 경우(여행전)
  <당일여행인 경우>
  · 여행개시 3일전까지 계약조건 변경 통보 시 → 계약금 환급
  · 여행개시 2일전까지 계약조건 변경 통보 시 → 계약금 환급 및 요금의 10% 배상
  · 여행개시 1일전까지 계약조건 변경 통보 시 → 계약금 환급 및 요금의 20% 배상
  · 여행개시 계약조건 변경통보 또는 통보가 없을 시 → 계약금 환급 및 요금의 30% 배상
  <숙박여행인 경우>
  · 여행개시 5일전까지 계약조건 변경 통보 시 → 계약금 환급
  · 여행개시 2일전까지 계약조건 변경 통보 시 → 계약금 환급 및 요금의 10% 배상
  · 여행개시 1일전까지 계약조건 변경통보 시 → 계약금 환급 및 요금의 20% 배상
  · 여행당일 계약조건 변경통보 또는 통보가 없을 시 → 계약금 환급 및 요금의 30% 배상
  [비고]
  - 운송수단의 고장, 교통사고 등 운수업체의 고의ㆍ과실에 의한 경우도 포함함.

- 여행참가자 수의 미달로 여행사가 여행을 취소하는 경우(사전 통지기일 미준수) → 계약금 환급 및 계약금의 100%(위약금) 배상
- 천재지변, 전란, 정부의 명령, 운송·숙박기관 등의 파업·휴업 등으로 여행의 목적을 달성할 수 없는 사유로 취소하는 경우 → 계약금 환급
[비고]
- 국내여행 표준약관과 동일하게 규정함.

[2) 여행사의 계약조건 위반으로 인한 피해(여행 후)]
→ 여행자가 입은 손해배상

[3) 여행사 또는 여행종사자의 고의 또는 과실로 인한 여행자의 피해]
→ 여행자가 입은 손해배상

[4) 여행 중 위탁수하물의 분실, 도난, 기타사고로 인한 피해]
→ 여행자가 입은 손해배상

[5) 여행사의 고의‧과실로 인해 여행일정의 지연 또는 운송 미완수]
→ 여행자가 입은 손해배상

[6) 1급 감염병 발생으로 사업자 또는 여행자가 계약해제를 요청한 경우]
- 여행일정에 포함된 지역·시설에 대해 집합금지ㆍ시설폐쇄ㆍ시설운영중단 등 행정명령 발령되어 계약을 이행할 수 없는 경우, 계약체결 이후 여행지역이나 여행자의 거주 출발(지역)이 특별재난지역으로 선포되어 계약을 이행할 수 없는 경우, 계약체결 이후 필수 사회·경제활동 이외의 활동이 사실상 제한(사회적 거리두기 3단계 및 이에 준하는 조치)되어 계약을 이행할 수 없는 경우 → 위약금 없이 계약금 환급
- 계약체결 이후 여행지역에 재난사태가 선포되어 계약을 이행하기 상당히 어려운 경우, 계약체결 이후 여행지역에 감염병 위기경보 심각단계가 발령되고 정부의 여행 취소·연기 및 이동자제 권고(사회적 거리두기 2단계 및 2.5단계 조치) 등으로 계약을 이행하기 상당히 어려운 경우 → 위약금 50% 감경
[비고]
- 「감염병의 예방 및 관리에 관한 법률」상의 1급 감염병을 의미함
- 사업자는 이미 지급받은 여행요금(계약금 포함) 등에서 위약금 감경 후 잔액을 이용자에게 환급함', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=80', '2026-11-29'),
('TRV', '고시', '소비자분쟁해결기준', '별표 2 국외여행', '공정거래위원회고시 제2025-14호', '2025-12-18', '④ 국외 여행

[1) 여행취소로 인한 피해]
- 여행사의 귀책사유로 여행사가 취소하는 경우 → 여행자가 입은 손해배상
  · 여행개시 30일전까지(∼30) 통보 시 → 계약금 환급
  · 여행개시 20일전까지(29∼20) 통보 시 → 여행요금의 10% 배상
  · 여행개시 10일전까지(19∼10) 통보 시 → 여행요금의 15% 배상
  · 여행개시 8일전까지(9∼8) 통보 시 → 여행요금의 20% 배상
  · 여행개시 1일전까지(7∼1) 통보 시 → 여행요금의 30% 배상
  · 여행 당일 통보 시 → 여행요금의 50% 배상

- 여행자의 여행계약 해제 요청이 있는 경우
  · 여행개시 30일전까지(∼30) 통보 시 → 계약금 환급
  · 여행개시 20일전까지(29∼20) 통보 시 → 여행요금의 10% 배상
  · 여행개시 10일전까지(19∼10) 통보 시 → 여행요금의 15% 배상
  · 여행개시 8일전까지(9∼8) 통보 시 → 여행요금의 20% 배상
  · 여행개시 1일전까지(7∼1) 통보 시 → 여행요금의 30% 배상
  · 여행 당일 통보 시 → 여행요금의 50% 배상

- 여행참가자 수의 미달로 여행개시 7일전까지 여행계약 해제 통지 시 → 계약금 환급
- 여행참가자 수의 미달로 인한 여행 개시 7일전 까지 통지기일 미준수
  · 여행개시 1일전까지 통지 시 → 여행요금의 30% 배상
  · 여행출발 당일 통지 시 → 여행요금의 50% 배상
- 천재지변, 전란, 정부의 명령, 운송·숙박기관 등의 파업·휴업 등으로 여행의 목적을 달성할 수 없는 사유로 취소하는 경우 → 계약금 환급
[비고]
- 정부의 명령은 외교부가 발령하는 여행경보 3단계(철수권고)와 4단계(여행금지)를 말함

[2) 여행사의 계약조건 위반으로 인한 피해(여행후)]
→ (신체손상 없을 때) 최대 여행 대금 범위내에서 배상
→ (신체손상시) 위자료, 치료비, 휴업손해 등 배상

[3) 여행계약의 이행에 있어 여행종사자의 고의 또는 과실로 여행자에게 손해를 끼쳤을 경우]
→ 여행자가 입은 손해배상

[4) 여행 출발 이후 소비자와 사업자의 귀책사유 없이 당초 계약과 달리 이행되지 않은 일정이 있는 경우]
→ 사업자는 이행되지 않은 일정에 해당하는 금액을 소비자에게 환급
[비고]
- 단, 사업자가 이미 비용을 지급하고 환급받지 못하였음을 소비자에게 입증하는 경우와 별도의 비용 지출이 없음을 입증하는 경우는 제외함.

[5) 여행 출발 이후 당초 계획과 다른 일정으로 대체되는 경우]
- 당초 일정의 소요 비용보다 대체 일정의 소요 비용이 적게 든 경우 → 사업자는 그 차액을 소비자에게 환급

[6) 감염병 발생으로 사업자 또는 여행자가 계약해제를 요청한 경우]
- 외국정부가 우리 국민에 대해 입국금지·격리조치 및 이에 준하는 명령을 발령하여 계약을 이행할 수 없는 경우, 계약체결 이후 외교부가 여행지역ㆍ국가에 여행경보 3단계(철수권고)ㆍ4단계(여행금지)를 발령하여 계약을 이행할 수 없는 경우, 항공ㆍ철도ㆍ선박 등의 운항이 중단되어 계약을 이행할 수 없는 경우 → 위약금 없이 계약금 환급
- 계약체결 이후 외교부가 여행지역·국가에 특별여행주의보를 발령하거나 세계보건기구(WHO)가 감염병 경보 6단계(세계적 대유행, 팬데믹)·5단계를 선언하여 계약을 이행하기 상당히 어려운 경우 → 위약금 50% 감경
[비고]
- 사업자는 이미 지급받은 여행요금(계약금 포함) 등에서 위약금 감경 후 잔액을 여행자에게 환급함
- 세계보건기구(WHO)가 감염병 경보 5단계를 선언한 경우는 감염병이 발생한 해당지역에 한함', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=82', '2026-11-29'),
('PRF', '고시', '소비자분쟁해결기준', '별표 2 공연업(영화 및 비디오물 상영업 제외)', '공정거래위원회고시 제2025-14호', '2025-12-18', '①공연업 (영화 및 비디오물 상영업 제외)

[1) 공연이 취소되거나 관람일이 연기되어 고객이 입장료의 환급을 요구할 때]
- 공연업자의 귀책사유로 취소된 경우 → 입장료 환급 및 입장료의 10% 배상
- 천재지변 등 불가항력의 경우 → 입장료 환급
[비고]
- 관람권을 할인 판매한 경우에는 거래가격을 기준으로 하되, 이는 사업자가 입증함.

[2) 관객의 환급 요구 시]
- 공연일 10일전까지 → 전액환급
- 공연일 7일전까지 → 10% 공제 후 환급
- 공연일 3일전까지 → 20% 공제 후 환급
- 공연일 1일전까지 → 30% 공제 후 환급
- 공연당일 공연시작 전까지 → 90% 공제 후 환급
- 단, 공연 3일전까지는 예매 후 24시간 이내 취소 시 → 전액 환급(비영업일은 시간계산에서 제외)

[3) 공연내용이 계약과 다른 경우(중요 출연자 교체, 예정 공연시간 1/2이하 공연 등)]
→ 입장료 환급 및 입장료의 10% 배상

[4) 공연자에게 책임있는 사유로 인하여 공연이 30분 이상 지연된 경우]
- 전체 공연 관람 → 입장료의 10% 환급
- 공연 중단 → 입장료 환급 및 입장료의 10% 배상

[5) 공연 입장권을 구입한자가 관람시간 표기 오류로 인하여 공연을 관람하지 못한 경우]
→ 입장료 환급 및 입장료의 20% 배상

[6) 전염병, 전염성 독감 등과 같은 사유로 공연을 관람하지 못한 경우]
→ 후일 공연기회 부여 또는 위약금 없이 취소
[비고]
- 공연은 실내공연에 한하며, 전염병, 전염성 독감 등은 소비자가 입증', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=46', '2026-11-29'),
('PRF', '고시', '소비자분쟁해결기준', '별표 2 영화관람', '공정거래위원회고시 제2025-14호', '2025-12-18', '② 영화관람

[1) 소비자의 사정으로 취소한 경우]
- 영화상영 시작 전 20분까지 요청 시 → 입장료 환급
- 영화상영 시작 전 20분에서 시작 시까지 요청 시 → 입장요금의 50% 환급
- 영화상영 시작 후 요청 시 → 환급불가

[2) 사업자의 귀책사유로 상영이 지연된 경우]
- 상영 예정시간보다 30분 이상 지연 → 입장료 환급
- 상영 예정시간보다 한 시간 이상 지연 → 입장요금의 두 배 환급

[3) 사업자의 귀책사유로 상영이 중단된 경우]
- 상영 중 10분 이상 또는 2회 이상 중단된 경우 → 입장료 환급
- 상영 중 30분 이상 또는 3회 이상 중단된 경우 → 입장요금의 두 배 환급', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=47', '2026-11-29'),
('COMMON', '법률', '민법', '제536조(동시이행의 항변권)', '법률 제21454호', '2026-03-17', '제536조(동시이행의 항변권) ①쌍무계약의 당사자 일방은 상대방이 그 채무이행을 제공할 때 까지 자기의 채무이행을 거절할 수 있다. 그러나 상대방의 채무가 변제기에 있지 아니하는 때에는 그러하지 아니하다.
②당사자 일방이 상대방에게 먼저 이행하여야 할 경우에 상대방의 이행이 곤란할 현저한 사유가 있는 때에는 전항 본문과 같다.', 'https://www.law.go.kr/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900158770', '2026-11-29'),
('COMMON', '법률', '약관의 규제에 관한 법률', '제10조(채무의 이행)', '법률 제20239호', '2024-08-07', '제10조(채무의 이행) 채무의 이행에 관하여 정하고 있는 약관의 내용 중 다음 각 호의 어느 하나에 해당하는 내용을 정하고 있는 조항은 무효로 한다.
1. 상당한 이유 없이 급부(給付)의 내용을 사업자가 일방적으로 결정하거나 변경할 수 있도록 권한을 부여하는 조항
2. 상당한 이유 없이 사업자가 이행하여야 할 급부를 일방적으로 중지할 수 있게 하거나 제3자에게 대행할 수 있게 하는 조항 [전문개정 2010.3.22]', 'https://www.law.go.kr/LSW/lsLinkProc.do?joNo=001000&lsClsCd=L&lsNm=%EC%95%BD%EA%B4%80%EC%9D%98+%EA%B7%9C%EC%A0%9C%EC%97%90+%EA%B4%80%ED%95%9C+%EB%B2%95%EB%A5%A0&mode=11', '2026-11-29'),
('COMMON', '법률', '전자금융거래법', '제13조제1항', '법률 제22048호', '2026-10-02', '제13조(지급의 효력발생시기) ①전자지급수단을 이용하여 자금을 지급하는 경우에는 그 지급의 효력은 다음 각 호의 어느 하나에서 정한 때에 생긴다.
1. 전자자금이체의 경우 : 거래지시된 금액의 정보에 대하여 수취인의 계좌가 개설되어 있는 금융회사 또는 전자금융업자의 계좌의 원장에 입금기록이 끝난 때
2. 전자적 장치로부터 직접 현금을 출금하는 경우 : 수취인이 현금을 수령한 때
3. 선불전자지급수단 및 전자화폐로 지급하는 경우 : 거래지시된 금액의 정보가 수취인이 지정한 전자적 장치에 도달한 때
4. 그 밖의 전자지급수단으로 지급하는 경우 : 거래지시된 금액의 정보가 수취인의 계좌가 개설되어 있는 금융회사 또는 전자금융업자의 전자적 장치에 입력이 끝난 때', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1025294825', '2026-11-29'),
('COMMON', '법률', '독점규제 및 공정거래에 관한 법률', '제45조제1항 본문 및 제6호', '법률 제22043호', '2026-10-02', '제45조(불공정거래행위의 금지) ① 사업자는 다음 각 호의 어느 하나에 해당하는 행위로서 공정한 거래를 해칠 우려가 있는 행위(이하 “불공정거래행위”라 한다)를 하거나, 계열회사 또는 다른 사업자로 하여금 이를 하도록 하여서는 아니 된다.
6. 자기의 거래상의 지위를 부당하게 이용하여 상대방과 거래하는 행위', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029551809', '2026-11-29'),
('TRV', '법률', '관광진흥법', '제14조(여행계약 등)', '법률 제21584호', '2026-10-29', '제14조(여행계약 등) ① 여행업자는 여행자와 계약을 체결할 때에는 여행자를 보호하기 위하여 문화체육관광부령으로 정하는 바에 따라 해당 여행지에 대한 안전정보를 서면으로 제공하여야 한다. 해당 여행지에 대한 안전정보가 변경된 경우에도 또한 같다.
② 여행업자는 여행자와 여행계약을 체결하였을 때에는 그 서비스에 관한 내용을 적은 여행계약서(여행일정표 및 약관을 포함한다. 이하 같다) 및 보험 가입 등을 증명할 수 있는 서류를 여행자에게 내주어야 한다.
③ 여행업자는 여행일정(선택관광 일정을 포함한다)을 변경하려면 문화체육관광부령으로 정하는 바에 따라 여행자의 사전 동의를 받아야 한다. [전문개정 2009.3.25]', 'https://www.law.go.kr/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=1000558446', '2026-11-29'),
('PHM', '법률', '약사법', '제47조제9항', '법률 제21692호', '2026-11-27', '⑨ 약국 개설자 또는 의료기관 개설자가 의약품공급자에게 제8항에서 정한 기간이 지난 후에 의약품 거래 대금을 지급하는 경우에는 그 초과기간에 대하여 연 100분의 20 이내에서 「은행법」에 따른 은행이 적용하는 연체금리 등 경제사정을 고려하여 보건복지부장관이 정하여 고시하는 이율에 따른 이자를 지급하여야 한다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1032074757', '2026-11-29'),
('COMMON', '시행령', '전자상거래 등에서의 소비자보호에 관한 법률 시행령', '제28조의3(예치된 결제대금의 지급방법)', '대통령령 제36507호', '2026-07-21', '제28조의3(예치된 결제대금의 지급방법) 제19조의3제1항에 따른 제3자(이하 “제3자”라 한다)는 예치된 결제대금을 법 제24조제4항에 따라 다음 각 호의 방법으로 통신판매업자에게 지급하거나 소비자에게 환급한다.
1. 제3자는 재화등을 구매한 소비자(그 소비자의 동의를 받은 경우에는 재화등을 공급받을 자를 포함한다. 이하 제2호 및 제3호에서 같다)에게 재화등을 공급받은 사실을 재화등을 공급받은 날부터 3영업일(거래당사자가 3영업일보다 긴 기간으로 약정한 경우에는 그 기간을 말한다. 이하 같다) 이내에 통보해 주도록 요청하여야 하며, 소비자로부터 재화등을 공급받은 사실을 통보받은 후에 통신판매업자에게 결제대금을 지급한다.
2. 제3자는 제1호에 따른 통보 요청 시에 소비자가 재화등을 공급받은 날부터 3영업일이 지나도록 재화등을 공급받은 사실을 통보하지 아니하면 통신판매업자에게 결제대금을 지급할 수 있다는 사실을 소비자에게 고지하여야 한다.
3. 소비자가 재화등을 공급받은 날부터 3영업일이 지나도록 정당한 사유를 제시하지 아니하고 그 공급받은 사실을 통보하지 아니하는 경우에는 다음 각 목의 어느 하나에 해당할 때에 통신판매업자에게 결제대금을 지급할 수 있다.
가. 소비자가 제2호에 따른 고지를 받고도 재화등을 공급받은 사실을 그 기간 내에 통보하지 아니하였을 때
나. 제3자가 제2호에 따른 고지를 하지 아니한 경우에는 제3자가 그 사실을 소비자에게 고지한 후 3영업일이 지났을 때
4. 제3자가 통신판매업자에게 결제대금을 지급하기 전에 소비자가 그 결제대금을 환급받을 사유가 발생한 경우에는 그 결제대금을 소비자에게 환급한다.', 'https://law.go.kr/lsLinkCommonInfo.do?lspttninfSeq=63498', '2026-11-29'),
('COMMON', '시행령', '전자상거래 등에서의 소비자보호에 관한 법률 시행령', '제21조의3(지연배상금의 이율)', '대통령령 제36507호', '2026-07-21', '제21조의3(지연배상금의 이율) 법 제18조제2항 각 호 외의 부분 후단에서 “대통령령으로 정하는 이율”이란 연 100분의 15를 말한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lspttninfSeq=63485', '2026-11-29'),
('COMMON', '시행령', '전자상거래 등에서의 소비자보호에 관한 법률 시행령', '제23조(채무의 상계)', '대통령령 제36507호', '2026-07-21', '제23조(채무의 상계) ① 결제업자는 소비자가 다음 각 호의 방법으로 상계(相計)를 요청할 경우 법 제18조제6항 후단에 따라 즉시 상계할 수 있다.
1. 환급금액 등을 적은 서면(전자문서를 포함한다)에 의할 것
2. 법 제17조제1항 각 호 또는 같은 조 제3항의 기간 내에 청약철회등을 한 사실 및 법 제18조제1항에 따라 재화등을 반환하였음을 증명하는 자료(소비자가 재화등을 계약서에 적힌 통신판매업자의 주소로 반환하였으나 수취 거절된 경우에는 그 증명자료)를 첨부할 것
② 결제업자는 제1항에 따라 상계한 경우 그 사실 및 금액명세 등을 적은 서면(전자문서를 포함한다)을 해당 통신판매업자 및 소비자에게 지체 없이 보내야 한다.
③ 제1항 및 제2항에서 규정한 사항 외에 결제업자의 상계에 필요한 사항은 총리령으로 정한다.', 'https://law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lspttninfSeq=63487', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제24조제2항', '법률 제21312호', '2026-07-21', '제24조(소비자피해보상보험계약등) ② 통신판매업자는 제1항에도 불구하고 선지급식 통신판매를 할 때 소비자가 제13조제2항제10호에 따른 결제대금예치의 이용 또는 통신판매업자의 소비자피해보상보험계약등의 체결을 선택한 경우에는 소비자가 결제대금예치를 이용하도록 하거나 소비자피해보상보험계약등을 체결하여야 한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1031806415', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제24조제3항', '법률 제21312호', '2026-07-21', '제24조(소비자피해보상보험계약등) ③ 제2항은 소비자가 다음 각 호의 어느 하나에 해당하는 거래를 하는 경우에는 적용하지 아니한다.
1. 삭제 <2013. 5. 28.>
2. 「여신전문금융업법」 제2조제3호에 따른 신용카드로 재화등의 대금을 지급하는 거래. 이 경우 소비자가 재화등을 배송받지 못한 때에는 「여신전문금융업법」 제2조제2호의2에 따른 신용카드업자는 구매대금 결제 취소 등 소비자피해의 예방 및 회복을 위하여 협력하여야 한다.
3. 정보통신망으로 전송되거나 제13조제2항제10호에 따른 제3자가 배송을 확인할 수 없는 재화등을 구매하는 거래
4. 일정기간에 걸쳐 분할되어 공급되는 재화등을 구매하는 거래
5. 다른 법률에 따라 소비자의 구매안전이 충분히 갖추어진 경우 또는 제1호부터 제4호까지의 규정과 유사한 사유로 결제대금예치 또는 소비자피해보상보험계약등의 체결이 필요하지 아니하거나 곤란하다고 공정거래위원회가 정하여 고시하는 거래', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1031806215', '2026-11-29'),
('COMMON', '법률', '여신전문금융업법', '제18조의3(가맹점수수료율의 차별금지 등)', '법률 제21065호', '2025-10-01', '제18조의3(가맹점수수료율의 차별금지 등) ① 신용카드업자는 신용카드가맹점과의 가맹점수수료율을 정함에 있어서 공정하고 합리적으로 정하여야 하며 부당하게 가맹점수수료율을 차별하여서는 아니 된다.
② 금융위원회는 신용카드업자가 제1항에 따른 가맹점수수료율을 정함에 있어서 준수하여야 할 사항을 정하여야 한다.
③ 제1항에도 불구하고 신용카드업자는 대통령령으로 정하는 규모 이하의 영세한 중소신용카드가맹점(이하 “영세한 중소신용카드가맹점”이라 한다)에 대하여 금융위원회가 정하는 우대수수료율을 적용하여야 한다.
④ 대통령령으로 정하는 규모 이상의 대형 신용카드가맹점(이하 “대형신용카드가맹점”이라 한다)은 거래상의 우월적 지위를 이용하여 다음 각 호의 어느 하나에 해당하는 행위를 하여서는 아니 된다.
1. 신용카드업자에게 부당하게 낮은 가맹점수수료율을 정할 것을 요구하는 행위
2. 신용카드와 관련한 거래를 이유로 부당하게 보상금, 사례금 등 명칭 또는 방식 여하를 불문하고 대가(이하 “보상금등”이라 한다)를 요구하거나 받는 행위', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1030085979', '2026-11-29'),
('COMMON', '법률', '여신전문금융업법', '제19조제4항', '법률 제21065호', '2025-10-01', '제19조(가맹점의 준수사항) ④ 신용카드가맹점은 가맹점수수료를 신용카드회원이 부담하게 하여서는 아니 된다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029473165', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제14조(청약확인 등)', '법률 제21312호', '2026-07-21', '제14조(청약확인 등) ① 통신판매업자는 소비자로부터 재화등의 거래에 관한 청약을 받으면 청약 의사표시의 수신 확인 및 판매 가능 여부에 관한 정보를 소비자에게 신속하게 알려야 한다.
② 통신판매업자는 계약체결 전에 소비자가 청약내용을 확인하고, 정정하거나 취소할 수 있도록 적절한 절차를 갖추어야 한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029561457', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제15조(재화등의 공급 등)', '법률 제21312호', '2026-07-21', '제15조(재화등의 공급 등) ① 통신판매업자는 소비자가 청약을 한 날부터 7일 이내에 재화등의 공급에 필요한 조치를 하여야 하고, 소비자가 재화등을 공급받기 전에 미리 재화등의 대금을 전부 또는 일부 지급하는 통신판매(이하 “선지급식 통신판매”라 한다)의 경우에는 소비자가 그 대금을 전부 또는 일부 지급한 날부터 3영업일 이내에 재화등의 공급을 위하여 필요한 조치를 하여야 한다. 다만, 소비자와 통신판매업자 간에 재화등의 공급시기에 관하여 따로 약정한 것이 있는 경우에는 그러하지 아니하다.
② 통신판매업자는 청약을 받은 재화등을 공급하기 곤란하다는 것을 알았을 때에는 지체 없이 그 사유를 소비자에게 알려야 하고, 선지급식 통신판매의 경우에는 소비자가 그 대금의 전부 또는 일부를 지급한 날부터 3영업일 이내에 환급하거나 환급에 필요한 조치를 하여야 한다.
③ 통신판매업자는 소비자가 재화등의 공급 절차 및 진행 상황을 확인할 수 있도록 적절한 조치를 하여야 한다. 이 경우 공정거래위원회는 그 조치에 필요한 사항을 정하여 고시할 수 있다.
④ 제2항에 따라 선지급식 통신판매에서 재화등의 대금을 환급하거나 환급에 필요한 조치를 하여야 하는 경우에는 제18조제1항부터 제5항까지의 규정을 준용한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1027063765', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제3조(적용 제외)', '법률 제21312호', '2026-07-21', '제3조(적용 제외) ① 이 법의 규정은 사업자(「방문판매 등에 관한 법률」 제2조제6호의 다단계판매원은 제외한다. 이하 이 항에서 같다)가 상행위를 목적으로 구입하는 거래에는 적용하지 아니한다. 다만, 사업자라 하더라도 사실상 소비자와 같은 지위에서 다른 소비자와 같은 거래조건으로 거래하는 경우에는 그러하지 아니하다.
② 제13조제2항에 따른 계약내용에 관한 서면(전자문서를 포함한다. 이하 같다)의 교부의무에 관한 규정은 다음 각 호의 거래에는 적용하지 아니한다. 다만, 제1호의 경우에는 총리령으로 정하는 바에 따라 계약내용에 관한 서면의 내용이나 교부의 방법을 다르게 할 수 있다.
1. 소비자가 이미 잘 알고 있는 약관 또는 정형화된 거래방법에 따라 수시로 거래하는 경우로서 총리령으로 정하는 거래
2. 다른 법률(「민법」 및 「방문판매 등에 관한 법률」은 제외한다)에 이 법의 규정과 다른 방법으로 하는 계약서 교부의무 등이 규정되어 있는 거래
③ 통신판매업자가 아닌 자 사이의 통신판매중개를 하는 통신판매업자에 대하여는 제13조부터 제15조까지, 제17조부터 제19조까지의 규정을 적용하지 아니한다.
④ 「자본시장과 금융투자업에 관한 법률」의 투자매매업자ㆍ투자중개업자가 하는 증권거래, 대통령령으로 정하는 금융회사 등이 하는 금융상품거래 및 일상 생활용품, 음식료 등을 인접지역에 판매하기 위한 거래에 대하여는 제12조부터 제15조까지, 제17조부터 제20조까지 및 제20조의2를 적용하지 아니한다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900616827', '2026-11-29'),
('COMMON', '법률', '민법', '제387조(이행기와 이행지체)', '법률 제21454호', '2026-03-17', '제387조(이행기와 이행지체) ①채무이행의 확정한 기한이 있는 경우에는 채무자는 기한이 도래한 때로부터 지체책임이 있다. 채무이행의 불확정한 기한이 있는 경우에는 채무자는 기한이 도래함을 안 때로부터 지체책임이 있다.
②채무이행의 기한이 없는 경우에는 채무자는 이행청구를 받은 때로부터 지체책임이 있다.', 'https://www.law.go.kr/lsLinkProc.do?joNo=038700&lnkJoNo=undefined&lsClsCd=L&lsId=001706&lsNm=%EB%AF%BC%EB%B2%95&mode=4', '2026-11-29'),
('COMMON', '법률', '전자금융거래법', '제38조제2항', '법률 제22048호', '2026-10-02', '②금융회사 또는 전자금융업자는 다음 각 호의 어느 하나에 해당하는 거래에 따른 손실을 가맹점에 떠넘길 수 없다. 다만, 금융회사 또는 전자금융업자가 그 거래에 대하여 그 가맹점의 고의 또는 중대한 과실을 증명하는 경우에는 그 손실의 전부 또는 일부를 가맹점의 부담으로 할 수 있다는 취지의 계약을 가맹점과 체결한 경우에는 그러하지 아니하다.
1. 분실되거나 도난된 전자화폐등에 의한 거래
2. 위조되거나 변조된 전자화폐등에 의한 거래', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1030749569', '2026-11-29'),
('AIR', '시행령', '항공사업법 시행령', '제25조제1항부터 제4항까지', '대통령령 제36354호', '2026-06-03', '제25조(항공운임 등 총액에 대한 정보 제공) ① 항공운송사업자가 법 제62조제5항에 따라 항공교통이용자에게 제공하여야 하는 항공운임 등 총액(이하 “항공운임 등 총액”이라 한다)은 다음 각 호의 금액을 합산한 금액으로 한다.
1. 「공항시설법」 제32조제1항에 따른 사용료
2. 법 제14조제1항 또는 제2항에 따른 운임 및 요금
3. 해외 공항의 시설사용료
4. 「관광진흥개발기금법」 제2조제3항에 따른 출국납부금
5. 삭제 <2025. 5. 7.>
6. 그 밖에 항공운송사업자가 제공하는 항공교통서비스를 이용하기 위하여 항공교통이용자가 납부하여야 하는 금액
② 항공운송사업자는 법 제62조제5항에 따라 항공교통이용자에게 항공권을 표시ㆍ광고 또는 안내하는 경우에 항공운임 등 총액에 관한 정보를 제공하여야 한다.
③ 항공운송총대리점업자 및 법 제61조제10항에 따른 여행업자(이하 “여행업자”라 한다)는 법 제62조제5항에 따라 항공교통이용자에게 항공권 또는 항공권이 포함되어 있는 여행상품을 표시ㆍ광고 또는 안내하는 경우에 항공운임 등 총액에 관한 정보를 제공하여야 한다. 다만, 항공운임 등 총액이 여행상품 가격에 포함된 경우에는 항공운임 등 총액에 관한 정보를 제공한 것으로 본다.
④ 제2항 또는 제3항에 따라 항공권 또는 항공권이 포함되어 있는 여행상품을 표시ㆍ광고 또는 안내할 때 항공운임 등 총액에 관한 정보를 제공하는 기준은 다음 각 호와 같다.
1. 항공운임 등 총액이 편도인지 왕복인지를 명시할 것
2. 항공운임 등 총액에 포함된 유류할증료, 해외 공항의 시설사용료 등 발권일ㆍ환율 등에 따라 변동될 수 있는 항목의 변동가능 여부를 명시할 것
3. 항공권 또는 항공권이 포함되어 있는 여행상품을 표시 또는 광고할 때 항공교통이용자가 항공운임 등 총액을 쉽게 식별할 수 있도록 “항공운임 등 총액”의 글자 크기ㆍ형태 및 색상 등을 제1항 각 호의 사항과 차별되게 강조할 것
4. 출발ㆍ도착 도시 및 일자, 항공권의 종류 등이 구체적으로 명시된 항공권 또는 해당 항공권이 포함된 여행상품의 경우 유류할증료(환율에 따라 변동되는 유류할증료의 경우 항공운송사업자 또는 외국인 국제항공운송사업자가 적용하는 환율로 산정한 금액을 말한다)를 명시할 것', 'https://law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lspttninfSeq=139485', '2026-11-29'),
('ACC', '고시', '전자상거래 등에서의 상품 등의 정보제공에 관한 고시', 'Ⅲ.1. (27) 호텔/펜션 예약', '공정거래위원회고시 제2022-15호', '2023-01-01', '1. 국가 또는 지역명
2. 숙소 형태
3. 등급, 객실 타입
4. 사용가능 인원, 인원 추가 시 비용
5. 부대시설, 제공 서비스 (조식 등)
6. 취소 규정 (환불, 위약금 등)
7. 예약 담당 연락처', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=118005241', '2026-11-29'),
('PRF', '고시', '전자상거래 등에서의 상품 등의 정보제공에 관한 고시', 'Ⅲ.1. (36) 영화/공연', '공정거래위원회고시 제2022-15호', '2023-01-01', '1. 주최 또는 기획 (공연에 한함)
2. 주연 (공연에 한함)
3. 관람등급
4. 상영·공연시간
5. 상영·공연장소
6. 예매 취소 조건
7. 취소ㆍ환불방법
8. 소비자 상담 관련 전화번호', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=118005679', '2026-11-29'),
('AIR', '고시', '전자상거래 등에서의 상품 등의 정보제공에 관한 고시', 'Ⅲ.1. (29) 항공권', '공정거래위원회고시 제2022-15호', '2023-01-01', '1. 요금조건, 왕복ㆍ편도 여부
2. 유효기간
3. 제한사항 (출발일, 귀국일 변경가능 여부 등)
4. 티켓수령방법
5. 좌석종류
6. 가격에 포함되지 않은 내역 및 금액 (유류할증료, 공항이용료 등)
7. 취소 규정 (환불, 위약금 등)
8. 예약 담당 연락처', 'https://www.law.go.kr/LSW/flDownload.do?flSeq=118005471', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제20조(통신판매중개자의 의무와 책임)', '법률 제21312호', '2026-07-21', '제20조(통신판매중개자의 의무와 책임) ① 통신판매중개를 하는 자(이하 “통신판매중개자”라 한다)는 자신이 통신판매의 당사자가 아니라는 사실을 소비자가 쉽게 알 수 있도록 총리령으로 정하는 방법으로 미리 고지하여야 한다. <개정 2016. 3. 29.>
② 통신판매중개를 업으로 하는 자(이하 “통신판매중개업자”라 한다)는 통신판매중개를 의뢰한 자(이하 “통신판매중개의뢰자”라 한다)가 사업자인 경우에는 그 성명(사업자가 법인인 경우에는 그 명칭과 대표자의 성명)ㆍ주소ㆍ전화번호 등 대통령령으로 정하는 신원정보를 확인하여 청약이 이루어지기 전까지 소비자에게 제공하여야 한다. <개정 2016. 3. 29., 2026. 1. 20.>
③ 통신판매중개자는 사이버몰 등을 이용함으로써 발생하는 불만이나 분쟁의 해결을 위하여 그 원인 및 피해의 파악 등 필요한 조치를 신속히 시행하여야 한다. 이 경우 필요한 조치의 구체적인 내용과 방법 등은 대통령령으로 정한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1013515001', '2026-11-29'),
('PHM', '법률', '약사법', '제47조제10항', '법률 제21692호', '2026-11-27', '⑩ 제8항에 따른 의약품 거래 대금을 어음 또는 「하도급거래 공정화에 관한 법률」에 따른 어음대체결제수단으로 지급하는 경우에 대해서는 같은 법 제13조를 준용한다. 이 경우 “원사업자”는 “약국 개설자 또는 의료기관 개설자”로, “수급사업자”는 “의약품공급자”로, “하도급대금”은 “의약품 거래 대금”으로, “60일”은 “6개월”로, “100분의 40”은 “100분의 20”으로, “공정거래위원회”는 “보건복지부”로 본다. <신설 2015. 12. 22., 2023. 4. 18.>', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1032074757', '2026-11-29'),
('COMMON', '법률', '민법', '제548조(해제의 효과, 원상회복의무)', '법률 제21454호', '2026-03-17', '제548조(해제의 효과, 원상회복의무) ①당사자 일방이 계약을 해제한 때에는 각 당사자는 그 상대방에 대하여 원상회복의 의무가 있다. 그러나 제삼자의 권리를 해하지 못한다.
②전항의 경우에 반환할 금전에는 그 받은 날로부터 이자를 가하여야 한다.', 'https://www.law.go.kr/LSW/lsLinkProc.do?chrClsCd=010202&datClsCd=010102&joNo=054800000&lsNm=%EB%AF%BC%EB%B2%95&mode=10&print=print', '2026-11-29'),
('PHM', '시행규칙', '약사법 시행규칙', '제44조제1항제1호다목·라목 및 제6호가목·나목', '보건복지부령 제1210호', '2026-11-18', '제44조(의약품 유통관리 및 판매질서 유지를 위한 준수사항) ① 법 제47조제1항제4호나목에 따라 의약품의 품목허가를 받은 자, 수입자, 의약품 도매상(이하 “의약품공급자”라 한다), 약국등의 개설자, 그 밖에 법의 규정에 따라 의약품을 판매할 수 있는 자는 매점매석 등 시장질서를 어지럽히는 행위를 방지하기 위하여 다음 각 호의 사항을 준수하여야 한다.
1. 의약품공급자 및 약국등의 개설자는 의약품을 판매할 때 다음 각 목의 어느 하나에 해당하는 행위를 하지 아니할 것
다. 의약품공급자가 의약품 결제대금에 대한 담보 부족, 계약조건의 위반 등 정당한 사유 없이 특정 의약품 도매상, 약국등의 개설자 또는 의료기관에 의약품을 공급하지 않는 행위
라. 거래 상대방에게 특정한 의약품의 품목허가를 받은 자, 특정한 의약품의 수입자, 특정한 의약품 도매상, 특정한 약국등의 개설자 및 특정한 의료기관과의 의약품 거래를 제한하는 행위
6. 의약품 도매상은 제1호부터 제3호까지의 사항 외에도 다음 각 목의 사항을 준수할 것. 다만, 가목의 경우에는 의약품의 품목허가를 받은 자 및 수입자를 포함한다.
가. 특정한 의료기관의 개설자만을 위한 독점적 영업행위를 하지 아니할 것
나. 부당한 방법이나 가격으로 종합병원과 공급계약을 체결하고 의약품공급자에게 그 의약품의 공급을 강요하지 아니할 것', 'https://law.go.kr/lsLinkCommonInfo.do?lspttninfSeq=147570', '2026-11-29'),
('PHM', '시행규칙', '약사법 시행규칙', '제44조제4항', '보건복지부령 제1210호', '2026-11-18', '제44조(의약품 유통관리 및 판매질서 유지를 위한 준수사항) ④ 법 제47조제2항 단서 및 같은 조 제6항 단서에 따라 허용되는 금전, 물품, 편익, 노무, 향응, 그 밖의 경제적 이익(이하 “경제적 이익등”이라 한다)의 범위는 별표 2와 같다. <개정 2024. 10. 18., 2026. 11. 18.>', 'https://law.go.kr/lsLinkCommonInfo.do?lspttninfSeq=147570', '2026-11-29'),
('DLV', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제3조(적용 제외)', '법률 제21312호', '2026-07-21', '제3조(적용 제외) ① 이 법의 규정은 사업자(「방문판매 등에 관한 법률」 제2조제6호의 다단계판매원은 제외한다. 이하 이 항에서 같다)가 상행위를 목적으로 구입하는 거래에는 적용하지 아니한다. 다만, 사업자라 하더라도 사실상 소비자와 같은 지위에서 다른 소비자와 같은 거래조건으로 거래하는 경우에는 그러하지 아니하다.
② 제13조제2항에 따른 계약내용에 관한 서면(전자문서를 포함한다. 이하 같다)의 교부의무에 관한 규정은 다음 각 호의 거래에는 적용하지 아니한다. 다만, 제1호의 경우에는 총리령으로 정하는 바에 따라 계약내용에 관한 서면의 내용이나 교부의 방법을 다르게 할 수 있다.
1. 소비자가 이미 잘 알고 있는 약관 또는 정형화된 거래방법에 따라 수시로 거래하는 경우로서 총리령으로 정하는 거래
2. 다른 법률(「민법」 및 「방문판매 등에 관한 법률」은 제외한다)에 이 법의 규정과 다른 방법으로 하는 계약서 교부의무 등이 규정되어 있는 거래
③ 통신판매업자가 아닌 자 사이의 통신판매중개를 하는 통신판매업자에 대하여는 제13조부터 제15조까지, 제17조부터 제19조까지의 규정을 적용하지 아니한다.
④ 「자본시장과 금융투자업에 관한 법률」의 투자매매업자ㆍ투자중개업자가 하는 증권거래, 대통령령으로 정하는 금융회사 등이 하는 금융상품거래 및 일상 생활용품, 음식료 등을 인접지역에 판매하기 위한 거래에 대하여는 제12조부터 제15조까지, 제17조부터 제20조까지 및 제20조의2를 적용하지 아니한다.', 'https://www.law.go.kr/LSW/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=900616827', '2026-11-29'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제19조(손해배상청구금액의 제한 등)', '법률 제21312호', '2026-07-21', '제19조(손해배상청구금액의 제한 등) ① 소비자에게 책임이 있는 사유로 재화등의 판매에 관한 계약이 해제된 경우 통신판매업자가 소비자에게 청구하는 손해배상액은 다음 각 호의 구분에 따라 정한 금액에 대금미납에 따른 지연배상금을 더한 금액을 초과할 수 없다.
1. 공급한 재화등이 반환된 경우: 다음 각 목의 금액 중 큰 금액
가. 반환된 재화등의 통상 사용료 또는 그 사용으로 통상 얻을 수 있는 이익에 해당하는 금액
나. 반환된 재화등의 판매가액(販賣價額)에서 그 재화등이 반환된 당시의 가액을 뺀 금액
2. 공급한 재화등이 반환되지 아니한 경우: 그 재화등의 판매가액에 해당하는 금액
② 공정거래위원회는 통신판매업자와 소비자 간의 손해배상청구에 따른 분쟁의 원활한 해결을 위하여 필요하면 제1항에 따른 손해배상액을 산정하기 위한 기준을 정하여 고시할 수 있다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1024961823', '2026-11-30'),
('DLV', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제20조의2(통신판매중개자 및 통신판매중개의뢰자의 책임)', '법률 제21312호', '2026-07-21', '제20조의2(통신판매중개자 및 통신판매중개의뢰자의 책임) ① 통신판매중개자는 제20조제1항의 고지를 하지 아니한 경우 통신판매중개의뢰자의 고의 또는 과실로 소비자에게 발생한 재산상 손해에 대하여 통신판매중개의뢰자와 연대하여 배상할 책임을 진다.
② 통신판매중개자는 제20조제2항에 따라 소비자에게 신원정보를 제공하지 아니하거나 제공한 신원정보가 사실과 달라 소비자에게 발생한 재산상 손해에 대하여 통신판매중개의뢰자와 연대하여 배상할 책임을 진다. 다만, 소비자에게 피해가 가지 아니하도록 상당한 주의를 기울인 경우에는 그러하지 아니하다.
③ 제20조제1항에 따른 고지에도 불구하고 통신판매업자인 통신판매중개자는 제12조부터 제15조까지, 제17조 및 제18조에 따른 통신판매업자의 책임을 면하지 못한다. 다만, 통신판매업자의 의뢰를 받아 통신판매를 중개하는 경우 통신판매중개의뢰자가 책임을 지는 것으로 약정하여 소비자에게 고지한 부분에 대하여는 통신판매중개의뢰자가 책임을 진다.
④ 통신판매중개의뢰자(사업자의 경우에 한정한다)는 통신판매중개자의 고의 또는 과실로 소비자에게 발생한 재산상 손해에 대하여 통신판매중개자의 행위라는 이유로 면책되지 아니한다. 다만, 소비자에게 피해가 가지 아니하도록 상당한 주의를 기울인 경우에는 그러하지 아니하다.', 'https://www.law.go.kr/LSW/lsInfoP.do?ancNo=21312&ancYd=20260120&efYd=20260721&lsiSeq=282793', '2026-11-30');

-- 2026-12-01 추가: 국가법령정보센터 원문 확인. 거래 자격·공급/예매 증빙에 관한 근거이며 플랫폼 수수료율이나 지급 D+N을 정하지 않습니다.
-- 의약품: 약사법상 공급자·구매자 관계와 법정 판매 자격을 먼저 확인합니다. 소비자 대상 전자상거래 규정을 병원 B2B 거래에 자동 적용하지 않습니다.
INSERT INTO bank_settlement_db.safe_law_seed_stage (category, law_type, law_name, provision, version_label, effective_from, source_text, source_url, verified_at) VALUES
('PHM', '법률', '약사법', '제44조제1항', '법률 제21692호', '2026-11-27', '제44조(의약품 판매) ①약국 개설자(해당 약국에 근무하는 약사 또는 한약사를 포함한다. 제47조, 제48조 및 제50조에서도 같다)가 아니면 의약품을 판매하거나 판매할 목적으로 취득할 수 없다. 다만, 의약품의 품목허가를 받은 자 또는 수입자가 그 제조 또는 수입한 의약품을 이 법에 따라 의약품을 제조 또는 판매할 수 있는 자에게 판매하는 경우와 약학을 전공하는 대학의 학생이 보건복지부령으로 정하는 범위에서 의약품을 판매하는 경우에는 그러하지 아니하다. <개정 2007. 10. 17., 2015. 12. 29.>
②제1항에도 불구하고 다음 각 호의 어느 하나에 해당하는 자는 의약품을 판매하거나 판매할 목적으로 의약품을 취득할 수 있다. <개정 2012. 5. 14., 2016. 12. 2.>
1. 제91조에 따라 설립된 한국희귀ㆍ필수의약품센터
1의2. 제44조의2에 따라 등록한 안전상비의약품 판매자(제44조의2제1항에 따른 안전상비의약품을 판매하는 경우만 해당한다)
2. 제45조에 따라 허가를 받은 한약업사 및 의약품 도매상', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1032073723', '2026-12-01'),
('PHM', '법률', '약사법', '제45조제1항', '법률 제21692호', '2026-11-27', '제45조(의약품 판매업의 허가) ①제44조 제2항 제2호에 따른 한약업사 및 의약품도매상이 되려는 자는 보건복지부령이 정하는 바에 따라 시장ㆍ군수ㆍ구청장의 허가를 받아야 한다. 허가 받은 사항을 변경할 경우에도 또한 같다. <개정 2008. 2. 29., 2010. 1. 18., 2011. 6. 7.>
② 제1항에 따라 허가를 받으려는 한약업사 또는 의약품 도매상은 다음 각 호의 구분과 같이 시설을 갖추어야 한다. <개정 2011. 3. 30., 2014. 3. 18., 2015. 1. 28.>
1. 한약업사는 영업소와 그 밖에 대통령령으로 정하는 기준에 맞는 시설
2. 의약품 도매상은 영업소와 창고 및 그 밖에 대통령령으로 정하는 기준에 맞는 시설. 이 경우 창고의 면적은 165제곱미터 이상이어야 한다. 다만, 수입의약품ㆍ시약ㆍ원료의약품만을 취급하는 경우에는 창고의 면적이 66제곱미터 이상이어야 하고, 동물용의약품만을 취급하는 경우에는 창고의 면적이 33제곱미터 이상이어야 하며, 한약ㆍ의료용고압가스 및 방사성의약품만을 취급하는 경우에는 창고의 면적기준을 적용하지 아니한다.
③제1항에 따른 한약업사는 보건복지부령이 정하는 지역에 한정하여 대통령령으로 정하는 한약업사시험에 합격한 자에게 허가한다. <개정 2008. 2. 29., 2010. 1. 18.>
④제1항에 따라 허가를 받은 한약업사는 환자가 요구하면 기존 한약서에 실린 처방 또는 한의사의 처방전에 따라 한약을 혼합 판매할 수 있다.
⑤제1항에 따라 허가를 받은 의약품 도매상은 약사를 두고 업무를 관리하게 하여야 하며, 한약 도매상은 다음 각 호의 어느 하나에 해당하는 자를 두고 업무를 관리하게 하여야 한다. 다만, 의약품 도매상 자신이 약사로서 업무를 직접 관리하거나, 한약 도매상이 다음 각 호의 어느 하나에 해당한 자로서 업무를 직접 관리하는 경우에는 그러하지 아니하다. <개정 2008. 2. 29., 2010. 1. 18.>
1. 약사
2. 한약사
3. 한약업사
4. 보건복지부장관이 인정하는 대학의 한약 관련 학과를 졸업한 자
⑥ 의약품 도매상 및 한약 도매상은 제5항에 따라 업무를 관리하는 자를 두려는 경우에는 보건복지부령으로 정하는 바에 따라 시장ㆍ군수ㆍ구청장에게 신고하여야 한다. 이 경우 시장ㆍ군수ㆍ구청장은 그 내용을 검토하여 이 법에 적합하면 신고를 수리하여야 한다. <신설 2011. 6. 7., 2019. 1. 15.>
⑦제1항에 따른 허가의 기준, 조건 및 관리에 필요한 사항은 보건복지부령으로 정한다. <개정 2008. 2. 29., 2010. 1. 18., 2011. 6. 7.>
⑧ 제5항에도 불구하고 보건복지부령으로 정하는 요건을 갖춘 다른 의약품 도매상에 의약품의 보관ㆍ배송 등 유통관리 업무를 위탁하는 경우에는 제5항에 따른 업무관리자를 두지 아니할 수 있다. 다만, 이 경우 해당 유통관리 업무를 위탁받는 자는 보건복지부령으로 정하는 바에 따라 제5항에 따른 업무관리자를 두어야 한다. <신설 2015. 12. 29.>', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1032072495', '2026-12-01'),
('PHM', '법률', '약사법', '제47조제1항제1호', '법률 제21692호', '2026-11-27', '제47조(의약품등의 판매 질서) ① 다음 각 호의 어느 하나에 해당하는 자는 의약품등의 유통 체계 확립과 판매 질서 유지를 위하여 다음 사항을 지켜야 한다. <개정 2015. 12. 29., 2023. 4. 18.>
1. 의약품공급자는 다음 각 목의 어느 하나에 해당하는 행위를 할 수 없다.
가. 의약품의 소매
나. 약국개설자, 안전상비의약품 판매자, 한약업사, 법률 제8365호 약사법 전부개정법률 부칙 제5조에 따른 약업사 또는 매약상(이하 “약국등의 개설자”라 한다), 다른 의약품 도매상, 그 밖에 이 법에 따라 의약품을 판매할 수 있는 자 외의 자에게의 의약품 판매
2. 제1호에도 불구하고 의약품공급자는 공익 목적을 위한 경우 등 대통령령으로 정하는 사유에 해당하는 때에는 의약품을 소매하거나 판매할 수 있다.
3. 의약품 도매상 또는 약국등의 개설자는 다음 각 목의 사항을 준수하여야 한다.
가. 의약품공급자가 아닌 자로부터 의약품을 구입하지 아니할 것. 다만, 폐업하는 약국등의 개설자로부터 의약품을 구입하거나 의사 또는 치과의사가 처방한 의약품이 없어 약국개설자가 다른 약국개설자로부터 해당 의약품을 긴급하게 구입하는 경우에는 그러하지 아니하다.
나. 의약품 도매상의 경우 제45조제2항에 따라 갖춘 창고 외의 장소에 의약품을 보관하지 아니할 것
4. 의약품공급자, 약국등의 개설자 및 그 밖에 이 법에 따라 의약품을 판매할 수 있는 자는 다음 각 목의 사항을 준수하여야 한다.
가. 불량ㆍ위해 의약품 유통 금지, 의약품 도매상의 의약품 유통품질관리기준 준수 등 의약품등의 안전 및 품질 관련 유통관리에 관한 사항으로서 총리령으로 정하는 사항
나. 매점매석(買占賣惜) 등 시장 질서를 어지럽히는 행위, 약국의 명칭 등으로 소비자를 유인하는 행위나 의약품의 조제ㆍ판매 제한을 넘어서는 행위를 금지하는 등 의약품 유통관리 및 판매질서 유지와 관련한 사항으로서 보건복지부령으로 정하는 사항', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1032075217', '2026-12-01'),
('PHM', '법률', '약사법', '제47조의3제2항', '법률 제21692호', '2026-11-12', '제47조의3(의약품관리종합정보센터의 지정ㆍ운영 등) ① 보건복지부장관은 의약품의 생산ㆍ수입ㆍ공급 및 사용내역 등 의약품유통정보의 수집ㆍ조사ㆍ가공ㆍ이용ㆍ제공 및 연계를 위하여 대통령령으로 정하는 바에 따라 관계 전문기관 또는 단체를 의약품 유통정보관리기관(이하 "의약품관리종합정보센터"라 한다)으로 지정하여 그 업무를 수행하게 할 수 있다. <개정 2008.2.29, 2010.1.18, 2025.11.11>
② 의약품 품목허가를 받은 자ㆍ수입자 및 의약품 도매상은 의료기관, 약국 및 의약품 도매상에 의약품을 공급한 경우에는 의약품관리 종합정보센터에 그 공급 내역을 보건복지부령으로 정하는 바에 따라 제출하여야 한다. 다만, 보건복지부령으로 정하는 바에 따라 공급 내역의 확인이 가능한 방법으로 의약품을 공급한 때에는 이를 생략할 수 있다.
③ 의약품관리종합정보센터는 국가ㆍ지방자치단체, 그 밖의 공공단체 등에 대하여 의약품유통정보의 효율적관리를 위하여 필요한 자료의 제공을 요청할 수 있으며, 자료의 제공을 요청받은 국가ㆍ지방자치단체, 그 밖의 공공단체 등은 특별한 사유가 없는 한 이에 응하여야 한다. 이 경우 의약품관리종합정보센터에 제공되는 자료에 대하여는 사용료, 수수료 등을 면제한다.
④ 식품의약품안전처장은 의약품의 공급상황 등을 신속히 파악하기 위하여 의약품관리종합정보센터의 장과 협의하여 정하는 범위ㆍ방식에 따라 의약품관리종합정보센터의 장에게 제83조의9에 따른 의약품통합정보시스템에 제1항에 따른 의약품유통정보의 제공ㆍ연계를 요청할 수 있다. <개정 2025.11.11, 2026.5.26>
⑤ 보건복지부장관은 제50조제2항 단서에 따라 동물병원 개설자에게 판매된 전문의약품의 유통정보 등을 파악하기 위하여 의약품관리종합정보센터의 장에게 의약품관리종합정보센터가 운영하는 전산망을 「수의사법」 제12조의3에 따른 수의사처방관리시스템과 연계하여 운영하게 할 수 있다. <개정 2025.11.11>
⑥ 보건복지부장관 및 식품의약품안전처장은 의약품관리종합정보센터의 장에게 의약품 유통관리현황에 대하여 보고를 명할 수 있다. <개정 2025.11.11>
⑦ 보건복지부장관은 의약품관리종합정보센터의 운영에 사용되는 비용의 전부 또는 일부를 지원할 수 있다. <개정 2025.11.11>
⑧ 의약품관리종합정보센터의 운영 등에 관하여 필요한 사항은 대통령령으로 정한다. <개정 2025.11.11>
[본조신설 2007.10.17]
[제47조의2에서 이동 <2016.12.2>]', 'https://www.law.go.kr/lsLawLinkInfo.do?chrClsCd=010202&lsJoLnkSeq=1000531957', '2026-12-01'),
('PHM', '시행규칙', '약사법 시행규칙', '제45조제1항', '보건복지부령 제1210호', '2026-11-18', '제45조(의약품의 공급내역 보고 등) ① 의약품공급자는 법 제47조의3제2항 본문에 따라 의료기관, 약국, 의약품 도매상 및 안전상비의약품 판매자에 완제(完製)의약품(마약, 한외마약 및 향정신성의약품을 포함하되, 의료용고압가스는 제외한다)을 공급하는 경우에는 별지 제24호의2서식의 의약품 공급내역 현황을 전산매체(디스켓 또는 CD 등을 말한다)에 수록하거나 정보통신망을 이용하여 의약품관리종합정보센터의 장에게 제품을 출하할 때 보고해야 한다. 다만, 다음의 경우에는 각 호의 구분에 따른 서식의 의약품 공급내역 현황을 매월 다음 달 말일까지 보고할 수 있다. <개정 2015. 11. 11., 2016. 3. 24., 2017. 6. 28., 2021. 2. 19.>
1. 일반의약품: 별지 제24호서식
2. 보건복지부장관이 고시로 정하는 바에 따라 일련번호를 부착하지 아니하는 전문의약품: 별지 제24호의2서식
② 의약품공급자는 법 제47조의3제2항 단서에 따라 다음 각 호의 어느 하나에 해당하는 경우에는 제1항에 따른 보고를 생략할 수 있다. <신설 2021. 2. 19.>
1. 질병관리청장과 감염병의 예방ㆍ치료를 위한 의약품의 공급계약을 체결하여 질병관리청장이 정하는 기준에 따라 의약품을 공급하는 경우
2. 보건복지부장관이 긴급하게 의약품을 공급할 필요가 있다고 인정하는 경우(의약품관리종합정보센터가 법 제47조의3제3항에 따라 국가ㆍ지방자치단체, 그 밖의 공공단체 등에 대하여 의약품의 공급 내역의 제공을 요청할 수 있는 경우로 한정한다)', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lspttninfSeq=141211', '2026-12-01'),
('PHM', '시행규칙', '의약품 등의 안전에 관한 규칙', '제62조제2호·제4호', '총리령 제2174호', '2026-11-27', '제62조(의약품등의 안전 및 품질 관련 유통관리 준수사항) 법 제47조제1항제4호가목에 따라 의약품의 품목허가를 받은 자, 수입자, 의약품 도매상, 약국개설자, 안전상비의약품 판매자, 한약업사, 법률 제8365호 약사법 전부개정법률 부칙 제5조에 따른 약업사 또는 매약상 및 그 밖에 이 법에 따라 의약품을 판매할 수 있는 자는 의약품의 안전 및 품질 관련 유통관리를 위하여 다음 각 호의 사항을 준수해야 한다. <개정 2014. 8. 21., 2016. 6. 30., 2021. 9. 10.>
1. 삭제 <2015. 9. 25.>
2. 변질ㆍ변패(변질하여 썩는 것을 말한다. 이하 같다)ㆍ오염ㆍ손상되었거나 유효기한 또는 사용기한이 지난 의약품을 판매하거나 판매의 목적으로 저장ㆍ진열하지 않아야 하며, 의약품의 용기나 포장을 훼손하거나 변조하지 않을 것
3. 식품의약품안전처장 또는 지방청장이 수거하거나 폐기할 것을 명한 의약품을 판매하거나 판매의 목적으로 저장ㆍ진열하지 아니할 것
4. 약국개설자, 안전상비의약품판매자, 한약업사, 법률 제8365호 약사법 전부개정법률 부칙 제5조에 따른 약업사ㆍ매약상, 의약품 도매상 또는 법 제21조에 따라 약국을 관리하는 자는 불량의약품의 처리에 관한 기록을 작성하여 갖추어 두고 이를 1년간 보존할 것
5. 약국개설자, 한약업사 또는 의약품 도매상은 대한민국약전 또는 대한민국약전외한약(생약)규격집에 기준이 설정된 한약 중 제8호에 따른 품질관리 기준에 맞는 제품(이하 “규격품”이라 한다)으로 판매할 것을 식품의약품안전처장이 지정ㆍ고시한 한약의 경우 규격품이 아닌 것을 판매하거나 판매의 목적으로 저장ㆍ진열하지 아니할 것
6. 약국개설자, 한약업사 또는 의약품 도매상은 한약재를 판매하는 경우 원산지를 표시할 것
7. 식품의약품안전처장이 보건복지부장관과 협의하여 정하는 별표 6의 의약품 유통품질 관리기준에서 정하는 사항을 준수할 것
8. 식품의약품안전처장이 정하여 고시하는 한약재의 품질관리에 관한 사항을 준수할 것', 'https://law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lspttninfSeq=116517', '2026-12-01'),
('PHM', '법률', '약사법', '제50조제1항', '법률 제21692호', '2026-11-27', '제50조(의약품 판매) ①약국개설자 및 의약품판매업자는 그 약국 또는 점포 이외의 장소에서 의약품을 판매하여서는 아니 된다. 다만, 시장ㆍ군수ㆍ구청장의 승인을 받은 경우에는 예외로 한다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1032073741', '2026-12-01'),
('AIR', '법률', '항공사업법', '제62조제5항', '법률 제21189호', '2026-06-03', '제62조(운송약관 등의 비치 등) ⑤ 항공운송사업자, 항공운송총대리점업자 및 여행업자는 제14조제1항 및 제2항의 운임 및 요금을 포함하여 대통령령으로 정하는 바에 따라 항공교통이용자가 실제로 부담하여야 하는 금액의 총액(이하 “항공운임 등 총액”이라 한다)을 쉽게 알 수 있도록 항공교통이용자에게 해당 정보를 제공하여야 한다. <개정 2017. 8. 9.>', 'https://www.law.go.kr/LSW/lsInfoP.do?ancYnChk=0&chrClsCd=010202&efYd=20260603&lsiSeq=280131', '2026-12-01'),
('ACC', '시행규칙', '공중위생관리법 시행규칙', '제3조제1항', '보건복지부령 제1186호', '2026-07-14', '제3조(공중위생영업의 신고) ①법 제3조제1항에 따라 공중위생영업의 신고를 하려는 자는 제2조에 따른 공중위생영업의 종류별 시설 및 설비기준에 적합한 시설을 갖춘 후 별지 제1호서식의 신고서(전자문서로 된 신고서를 포함한다)에 다음 각 호의 서류를 첨부하여 시장ㆍ군수ㆍ구청장(자치구의 구청장을 말한다. 이하 같다)에게 제출해야 한다. <개정 2005. 6. 8., 2007. 1. 26., 2008. 6. 13., 2008. 6. 30., 2011. 2. 10., 2014. 9. 1., 2015. 7. 2., 2019. 9. 27., 2020. 8. 28.>
1. 영업시설 및 설비개요서
1의2. 영업시설 및 설비의 사용에 관한 권리를 확보하였음을 증명하는 서류, 「집합건물의 소유 및 관리에 관한 법률」 제3조에 따른 공용부분에서 사건ㆍ사고 등 발생 시 영업자의 배상책임을 담보하는 보험증서 또는 영업자의 배상책임 부담에 관한 공증서류[건물의 일부를 대상으로 숙박업 영업신고를 하는 경우(「집합건물의 소유 및 관리에 관한 법률」의 적용을 받는 경우를 말하며, 이하 같다)에만 해당한다]
2. 교육수료증(법 제17조제2항에 따라 미리 교육을 받은 경우에만 해당한다)
3. 삭제 <2012. 6. 29.>
4. 「국유재산법 시행규칙」 제14조제3항에 따른 국유재산 사용허가서(국유철도 정거장 시설 또는 군사시설에서 영업하려는 경우에만 해당한다)
5. 철도사업자(도시철도사업자를 포함한다)와 체결한 철도시설 사용계약에 관한 서류(국유철도외의 철도 정거장 시설에서 영업하려고 하는 경우에만 해당한다)
6. 삭제 <2020. 6. 4.>
[전문개정 2003. 6. 7.]', 'https://law.go.kr/LSW/lsLinkCommonInfo.do?lsJoLnkSeq=1021336227', '2026-12-01'),
('TRV', '법률', '관광진흥법', '제4조제1항', '법률 제21584호', '2026-10-29', '제4조(등록) ① 제3조제1항제1호부터 제4호까지의 규정에 따른 여행업, 관광숙박업, 관광객 이용시설업 및 국제회의업을 경영하려는 자는 특별자치시장ㆍ특별자치도지사ㆍ시장ㆍ군수ㆍ구청장(자치구의 구청장을 말한다. 이하 같다)에게 등록하여야 한다. <개정 2009. 3. 25., 2018. 6. 12.>', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1031337759', '2026-12-01'),
('PRF', '법률', '공연법', '제4조제2항·제3항', '법률 제21582호', '2026-10-29', '제4조(공연예술통합전산망) ① 문화체육관광부장관은 공중이 전산시스템을 이용하여 공연의 관람자 수 등을 신속하고 정확하게 알 수 있도록 하기 위하여 공연예술통합전산망을 운영하여야 한다.
② 다음 각 호의 어느 하나에 해당하는 자는 제1항에 따른 공연예술통합전산망을 통하여 공연 명칭ㆍ시간 및 기간, 공연 예매 및 결제금액 등 문화체육관광부령으로 정하는 공연 관련 정보(이하 “공연정보”라 한다)를 제공하여야 한다. 다만, 입장권 판매의 전부 위탁이 있는 경우에는 그 입장권 판매를 수탁받은 자에 한정한다.
1. 공연장운영자
2. 공연 입장권을 판매하는 자
3. 공연을 기획 또는 제작하는 자
③ 제2항에 따라 공연정보를 제공할 의무가 있는 자(입장권 판매의 위탁이 있는 경우에는 그 입장권 판매를 수탁받은 자를 말한다)는 공연정보를 고의적인 누락이나 조작 없이 공연예술통합전산망에 전송하여야 한다. 다만, 전산예매시스템에 의하여 발권되지 아니한 경우에는 그러하지 아니한다.
④ 문화체육관광부장관은 공연예술통합전산망의 효율적인 운영을 위하여 전담인력ㆍ조직 등 대통령령으로 정하는 요건을 충족하는 기관을 전담기관(이하 “공연예술통합전산망운영자”라 한다)으로 지정할 수 있으며, 공연장 등의 전산예매시스템 구축ㆍ운영 등에 필요한 경비를 지원할 수 있다.
⑤ 그 밖에 공연예술통합전산망의 운영 및 공연정보의 제공ㆍ전송 등에 필요한 사항은 대통령령으로 정한다.
[본조신설 2018. 12. 24.]', 'https://law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1027861827', '2026-12-01'),
('DLV', '법률', '생활물류서비스산업발전법', '제2조제1호', '법률 제21738호', '2026-06-02', '제2조(정의) 이 법에서 사용하는 용어의 뜻은 다음과 같다. <개정 2024. 1. 16.>
1. “생활물류서비스”란 「물류정책기본법」 제2조제1항제1호에 따른 물류에 관한 활동으로서 소비자의 요청에 따라 소형ㆍ경량 위주의 화물을 집화, 포장, 보관, 분류 등의 과정을 거쳐 배송하는 서비스 및 이륜자동차를 이용하여 직접 배송하거나 정보통신망 등을 활용하여 이를 중개하는 서비스를 말한다.', 'https://www.law.go.kr/lsInfoP.do?efYd=20260602&lsiSeq=286571', '2026-12-01'),

-- 위 추가 행은 각 도메인의 법적 거래 주체와 증빙 범위를 보강합니다. 수수료율, 플랫폼 지급일, 보류율은 계약 확인이 필요합니다.
-- 2026-12-01 추가: 의약품 외 5개 업종의 주체, 금액 표시, 이행·환불 증빙 근거. 각 source_text는 해당 조문에서 필요한 부분만 발췌합니다.
('AIR', '법률', '항공사업법', '제61조제1항제1호부터 제5호까지', '법률 제21189호', '2026-06-03', '제61조(항공교통이용자 보호 등) ① 항공교통사업자는 영업개시 30일 전까지 국토교통부령으로 정하는 바에 따라 항공교통이용자를 다음 각 호의 어느 하나에 해당하는 피해로부터 보호하기 위한 피해구제 절차 및 처리계획(이하 “피해구제계획”이라 한다)을 수립하고 이를 이행하여야 한다. 다만, 제12조제1항 각 호의 어느 하나에 해당하는 사유로 인한 피해에 대하여 항공교통사업자가 불가항력적 피해임을 증명하고, 제8항에 따른 항공교통이용자 보호기준을 준수한 경우에는 그러하지 아니하다. <개정 2025. 1. 31.>
1. 항공교통사업자의 운송 불이행 및 지연
2. 위탁수화물의 분실ㆍ파손
3. 항공권 초과 판매
4. 취소 항공권의 대금환급 지연
5. 탑승위치, 항공편 등 관련 정보 미제공으로 인한 탑승 불가
6. 그 밖에 항공교통이용자를 보호하기 위하여 국토교통부령으로 정하는 사항', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1030918853', '2026-12-01'),
('AIR', '고시', '항공교통이용자 보호기준', '제5조제1항', '국토교통부고시 제2026-116호', '2026-03-18', '제5조(수하물 피해 발생 시 조치) ① 항공운송사업자등은 위탁수하물의 분실 또는 파손으로 인한 손해에 대하여는 그 손해의 원인이 된 사실이 항공기상에서 또는 위탁수하물이 항공운송사업자등의 관리 하에 있는 기간 중에 발생한 경우에만 책임을 진다. 다만, 그 손해가 위탁수하물의 고유한 결함, 특수한 성질 또는 숨은 하자로 인하여 발생한 경우에는 그 범위에서 책임을 지지 아니한다.', 'https://www.law.go.kr/LSW/admRulInfoP.do?admRulSeq=2100000275630', '2026-12-01'),
('AIR', '시행령', '항공사업법 시행령', '제25조제3항', '대통령령 제36354호', '2026-06-03', '제25조(항공운임 등 총액에 대한 정보 제공) ③ 항공운송총대리점업자 및 법 제61조제10항에 따른 여행업자(이하 “여행업자”라 한다)는 법 제62조제5항에 따라 항공교통이용자에게 항공권 또는 항공권이 포함되어 있는 여행상품을 표시ㆍ광고 또는 안내하는 경우에 항공운임 등 총액에 관한 정보를 제공하여야 한다. 다만, 항공운임 등 총액이 여행상품 가격에 포함된 경우에는 항공운임 등 총액에 관한 정보를 제공한 것으로 본다. <개정 2017. 11. 10., 2025. 7. 22.>', 'https://www.law.go.kr/LSW/lsInfoP.do?ancYnChk=0&chrClsCd=010202&efYd=20260603&lsiSeq=286173', '2026-12-01'),
('ACC', '법률', '공중위생관리법', '제4조제1항', '법률 제21098호', '2026-11-12', '제4조(공중위생영업자의 준수사항) ①공중위생영업자는 그 이용자에게 건강상 위해요인이 발생하지 아니하도록 영업관련 시설 및 설비를 위생적이고 안전하게 관리하여야 한다.
②목욕장업을 하는 자는 다음 각 호의 사항을 지켜야 한다. <개정 2005. 3. 31., 2008. 2. 29., 2010. 1. 18., 2024. 10. 22.>
1. 제2조제1항제3호 가목의 서비스를 제공하는 경우 : 목욕장의 수질기준 및 수질검사방법 등 수질 관리에 관한 사항. 이 경우 세부기준은 보건복지부령으로 정한다.
2. 제2조제1항제3호 나목의 서비스를 제공하는 경우 : 다음 각 목의 사항
가. 위생기준 등에 관한 사항. 이 경우 세부기준은 보건복지부령으로 정한다.
나. 보건복지부령으로 정하는 바에 따라 청소년 출입시간을 준수할 것. 다만, 친권자 등 보호자를 동반하거나 그의 출입동의서를 받은 경우 또는 그 밖에 보건복지부령으로 정하는 경우는 제외한다.
③이용업을 하는 자는 다음 각호의 사항을 지켜야 한다. <개정 2008. 2. 29., 2008. 3. 28., 2010. 1. 18.>
1. 이용기구는 소독을 한 기구와 소독을 하지 아니한 기구로 분리하여 보관하고, 면도기는 1회용 면도날만을 손님 1인에 한하여 사용할 것. 이 경우 이용기구의 소독기준 및 방법은 보건복지부령으로 정한다.
2. 이용사면허증을 영업소안에 게시할 것
3. 이용업소표시등을 영업소 외부에 설치할 것
④미용업을 하는 자는 다음 각호의 사항을 지켜야 한다. <개정 2008. 2. 29., 2010. 1. 18.>
1. 의료기구와 의약품을 사용하지 아니하는 순수한 화장 또는 피부미용을 할 것
2. 미용기구는 소독을 한 기구와 소독을 하지 아니한 기구로 분리하여 보관하고, 면도기는 1회용 면도날만을 손님 1인에 한하여 사용할 것. 이 경우 미용기구의 소독기준 및 방법은 보건복지부령으로 정한다.
3. 미용사면허증을 영업소안에 게시할 것
⑤세탁업을 하는 자는 세제를 사용함에 있어서 국민건강에 유해한 물질이 발생되지 아니하도록 기계 및 설비를 안전하게 관리하여야 한다. 이 경우 유해한 물질이 발생되는 세제의 종류와 기계 및 설비의 안전관리에 관하여 필요한 사항은 보건복지부령으로 정한다. <개정 2008. 2. 29., 2010. 1. 18.>
⑥건물위생관리업을 하는 자는 사용장비 또는 약제의 취급시 인체의 건강에 해를 끼치지 아니하도록 위생적이고 안전하게 관리하여야 한다. <개정 2016. 2. 3.>
⑦제1항 내지 제6항의 규정에 의하여 공중위생영업자가 준수하여야 할 위생관리기준 기타 위생관리서비스의 제공에 관하여 필요한 사항으로서 그 각항에 규정된 사항외의 사항 및 감염병환자 기타 함께 출입시켜서는 아니되는 자의 범위와 목욕장내에 둘 수 있는 종사자의 범위등 건전한 영업질서유지를 위하여 영업자가 준수하여야 할 사항은 보건복지부령으로 정한다. <개정 2005. 3. 31., 2008. 2. 29., 2009. 12. 29., 2010. 1. 18.>
⑧ 공중위생영업자는 제2항제2호나목을 준수하기 위하여 필요한 경우 주민등록증 또는 그 밖의 나이를 확인할 수 있는 증표의 제시를 요구할 수 있으며, 정당한 사유 없이 증표를 제시하지 아니하는 사람의 입장을 제한할 수 있다. <신설 2024. 10. 22.>
[제목개정 2024. 10. 22.]', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1028696753', '2026-12-01'),
('ACC', '시행규칙', '공중위생관리법 시행규칙', '제7조 및 별표 4 제1호라목(1)', '보건복지부령 제1186호', '2026-07-14', '[별표 4] 공중위생영업자가 준수하여야 하는 위생관리기준 등(제7조 관련) 1. 숙박업자 라. 그 밖의 준수사항 (1) 숙박영업자는 업소 내에 숙박업신고증을, 접객대에 숙박요금표를 각각 게시해야 하며, 게시된 숙박요금을 준수해야 한다. 이 경우 숙박업자가 「전자상거래 등에서의 소비자보호에 관한 법률」 제21조의2에 따른 온라인 인터페이스(이하 "온라인 인터페이스"라 한다)를 숙박업에 활용하는 경우에는 온라인 인터페이스에도 숙박요금표를 게시해야 하며, 게시된 숙박요금을 준수해야 한다.', 'https://www.law.go.kr/flDownload.do?flSeq=167093765', '2026-12-01'),
('ACC', '시행규칙', '공중위생관리법 시행규칙', '제7조 및 별표 4 제1호라목(4)(가)', '보건복지부령 제1186호', '2026-07-14', '[별표 4] 공중위생영업자가 준수하여야 하는 위생관리기준 등(제7조 관련) 1. 숙박업자 라. 그 밖의 준수사항 (4) 건물의 일부를 대상으로 숙박업을 하는 경우에는 다음을 준수해야 한다. (가) 접객대, 로비, 입구 등에 건물의 일부를 대상으로 숙박업이 이루어지고 있다는 사실을 표시하고, 객실 입구에는 해당 객실의 운영책임자와 비상연락처를 표시해야 한다.', 'https://www.law.go.kr/flDownload.do?flSeq=167093765', '2026-12-01'),
('TRV', '법률', '관광진흥법', '제9조(보험 가입 등)', '법률 제21584호', '2026-10-29', '제9조(보험 가입 등) 관광사업자는 해당 사업과 관련하여 사고가 발생하거나 관광객에게 손해가 발생하면 문화체육관광부령으로 정하는 바에 따라 피해자에게 보험금을 지급할 것을 내용으로 하는 보험 또는 공제에 가입하거나 영업보증금을 예치(이하 “보험 가입 등”이라 한다)하여야 한다. <개정 2008. 2. 29., 2015. 5. 18.>', 'https://law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1033138405', '2026-12-01'),
('TRV', '시행규칙', '관광진흥법 시행규칙', '제18조제1항', '문화체육관광부령 제650호', '2026-10-29', '제18조(보험의 가입 등) ① 여행업의 등록을 한 자(이하 “여행업자”라 한다)는 법 제9조에 따라 그 사업을 시작하기 전에 여행계약의 이행과 관련한 사고로 인하여 관광객에게 피해를 준 경우 그 손해를 배상할 것을 내용으로 하는 보증보험 또는 영 제39조에 따른 공제(이하 “보증보험등”이라 한다)에 가입하거나 법 제45조에 따른 업종별 관광협회(업종별 관광협회가 구성되지 않은 경우에는 법 제45조에 따른 지역별 관광협회, 지역별 관광협회가 구성되지 않은 경우에는 법 제48조의9에 따른 광역 단위의 지역관광협의회)에 영업보증금을 예치하고 그 사업을 하는 동안(휴업기간을 포함한다) 계속하여 이를 유지해야 한다. 다만, 여행업자가 2024년 7월 1일부터 2026년 6월 30일까지의 기간 중 제17조제1항에 따라 휴업을 통보한 경우에는 해당 휴업을 한 날부터 6개월이 경과한 날의 다음 날부터 휴업기간이 끝나는 날까지의 기간은 제외한다. <개정 2008. 8. 26., 2017. 2. 28., 2021. 4. 19., 2024. 6. 7.>
② 여행업자 중에서 법 제12조에 따라 기획여행을 실시하려는 자는 그 기획여행 사업을 시작하기 전에 제1항에 따라 보증보험등에 가입하거나 영업보증금을 예치하고 유지하는 것 외에 추가로 기획여행과 관련한 사고로 인하여 관광객에게 피해를 준 경우 그 손해를 배상할 것을 내용으로 하는 보증보험등에 가입하거나 법 제45조에 따른 업종별 관광협회(업종별 관광협회가 구성되지 아니한 경우에는 법 제45조에 따른 지역별 관광협회, 지역별 관광협회가 구성되지 아니한 경우에는 법 제48조의9에 따른 광역 단위의 지역관광협의회)에 영업보증금을 예치하고 그 기획여행 사업을 하는 동안(기획여행 휴업기간을 포함한다) 계속하여 이를 유지하여야 한다. 다만, 기획여행 사업을 하려는 자가 2024년 7월 1일부터 2026년 6월 30일까지의 기간 중 제17조제1항에 따라 휴업을 통보한 경우에는 해당 휴업을 한 날부터 6개월이 경과한 날의 다음 날부터 기획여행 휴업기간이 끝나는 날까지의 기간은 제외한다. <개정 2010. 8. 17., 2017. 2. 28., 2024. 6. 7.>
③ 제1항 및 제2항에 따라 여행업자가 가입하거나 예치하고 유지하여야 할 보증보험등의 가입금액 또는 영업보증금의 예치금액은 직전 사업연도의 매출액(손익계산서에 표시된 매출액을 말한다) 규모에 따라 별표 3과 같이 한다. <개정 2010. 8. 17.>
④ 제1항부터 제3항까지의 규정에 따라 보증보험등에 가입하거나 영업보증금을 예치한 자는 그 사실을 증명하는 서류를 지체 없이 특별자치시장ㆍ특별자치도지사ㆍ시장ㆍ군수ㆍ구청장에게 제출하여야 한다. <개정 2009. 10. 22., 2019. 4. 25.>
⑤ 제1항부터 제3항까지의 규정에 따른 보증보험등의 가입, 영업보증금의 예치 및 그 배상금의 지급에 관한 절차 등은 문화체육관광부장관이 정하여 고시한다. <개정 2008. 3. 6.>
⑥ 야영장업의 등록을 한 자는 법 제9조에 따라 그 사업을 시작하기 전에 야영장 시설에서 발생하는 재난 또는 안전사고로 인하여 야영장 이용자에게 피해를 준 경우 그 손해를 배상할 것을 내용으로 하는 책임보험 또는 영 제39조에 따른 공제에 가입해야 한다. <신설 2019. 3. 4.>
⑦ 야영장업의 등록을 한 자가 제6항에 따라 가입해야 하는 책임보험 또는 공제는 다음 각 호의 기준을 충족하는 것이어야 한다. <신설 2019. 3. 4.>
1. 사망의 경우: 피해자 1명당 1억원의 범위에서 피해자에게 발생한 손해액을 지급할 것. 다만, 그 손해액이 2천만원 미만인 경우에는 2천만원으로 한다.
2. 부상의 경우: 피해자 1명당 별표 3의2에서 정하는 금액의 범위에서 피해자에게 발생한 손해액을 지급할 것
3. 부상에 대한 치료를 마친 후 더 이상의 치료효과를 기대할 수 없고 그 증상이 고정된 상태에서 그 부상이 원인이 되어 신체에 장애(이하 “후유장애”라 한다)가 생긴 경우: 피해자 1명당 별표 3의3에서 정하는 금액의 범위에서 피해자에게 발생한 손해액을 지급할 것
4. 재산상 손해의 경우: 사고 1건당 1억원의 범위에서 피해자에게 발생한 손해액을 지급할 것
⑧ 제7항에 따른 책임보험 또는 공제는 하나의 사고로 제7항제1호부터 제3호까지 중 둘 이상에 해당하게 된 경우 다음 각 호의 기준을 충족하는 것이어야 한다. <신설 2019. 3. 4.>
1. 부상당한 사람이 치료 중 그 부상이 원인이 되어 사망한 경우: 피해자 1명당 제7항제1호에 따른 금액과 제7항제2호에 따른 금액을 더한 금액을 지급할 것
2. 부상당한 사람에게 후유장애가 생긴 경우: 피해자 1명당 제7항제2호에 따른 금액과 제7항제3호에 따른 금액을 더한 금액을 지급할 것
3. 제7항제3호에 따른 금액을 지급한 후 그 부상이 원인이 되어 사망한 경우: 피해자 1명당 제7항제1호에 따른 금액에서 제7항제3호에 따른 금액 중 사망한 날 이후에 해당하는 손해액을 뺀 금액을 지급할 것
⑨ 특별자치시장ㆍ특별자치도지사ㆍ시장ㆍ군수ㆍ구청장은 여행업자가 가입한 보증보험등의 기간 만료 전에 여행업자에게 별지 제47호서식의 여행업 보증보험ㆍ공제 갱신 안내서를 발송할 수 있다. <신설 2021. 4. 19.>', 'https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1030900001', '2026-12-01'),
('TRV', '법률', '관광진흥법', '제3조제1항제1호', '법률 제21584호', '2026-10-29', '제3조(관광사업의 종류) ①관광사업의 종류는 다음 각 호와 같다. <개정 2007. 7. 19., 2015. 2. 3., 2022. 9. 27., 2023. 8. 8., 2024. 2. 27.>
1. 여행업 : 여행자 또는 운송시설ㆍ숙박시설, 그 밖에 여행에 딸리는 시설의 경영자 등을 위하여 그 시설 이용 알선이나 계약 체결의 대리, 여행에 관한 안내, 그 밖의 여행 편의를 제공하는 업', 'https://www.law.go.kr/lsInfoP.do?lsiSeq=285653', '2026-12-01'),
('PRF', '법률', '공연법', '제4조의2제1항제2호', '법률 제21582호', '2026-10-29', '제4조의2(입장권등의 부정구매 및 부정판매 금지 등) ① 누구든지 공연의 입장권ㆍ관람권 또는 할인권ㆍ교환권 등(이하 “입장권등”이라 한다)에 관하여 다음 각 호의 행위를 하여서는 아니 된다.
1. 부정구매: 「정보통신망 이용촉진 및 정보보호 등에 관한 법률」 제2조제1항제1호에 따른 정보통신망에서 정보시스템의 보안조치를 기술적으로 우회하는 등 최초 판매자가 정한 공정한 구입 과정을 우회 또는 방해하여 재판매를 목적으로 최초 판매자로부터 입장권등을 구매하는 행위
2. 부정판매: 입장권등을 판매하거나 그 판매를 위탁받은 자(제1호에 따른 최초 판매자를 포함하며, 이하 “입장권등을 판매하는 자”라 한다)의 동의를 받지 아니한 자가 상습 또는 영업으로 다른 사람에게 자신이 구입한 가격을 넘는 금액으로 입장권등을 판매하거나 이를 알선하는 행위
② 입장권등을 판매하는 자 또는 「전자상거래 등에서의 소비자보호에 관한 법률」 제2조제4호에 따른 통신판매중개를 업으로 하는 자(이하 “통신판매중개업자”라 한다)는 입장권등의 부정구매 및 부정판매 방지를 위하여 대통령령으로 정하는 필요한 조치를 하여야 한다.
③ 문화체육관광부장관은 입장권등의 부정구매 및 부정판매를 방지하기 위하여 노력하여야 한다.
[전문개정 2026. 2. 27.]', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lsJoLnkSeq=1025609297', '2026-12-01'),
('PRF', '법률', '공연법', '제4조의2제2항', '법률 제21582호', '2026-10-29', '제4조의2(입장권등의 부정구매 및 부정판매 금지 등) ① 누구든지 공연의 입장권ㆍ관람권 또는 할인권ㆍ교환권 등(이하 “입장권등”이라 한다)에 관하여 다음 각 호의 행위를 하여서는 아니 된다.
1. 부정구매: 「정보통신망 이용촉진 및 정보보호 등에 관한 법률」 제2조제1항제1호에 따른 정보통신망에서 정보시스템의 보안조치를 기술적으로 우회하는 등 최초 판매자가 정한 공정한 구입 과정을 우회 또는 방해하여 재판매를 목적으로 최초 판매자로부터 입장권등을 구매하는 행위
2. 부정판매: 입장권등을 판매하거나 그 판매를 위탁받은 자(제1호에 따른 최초 판매자를 포함하며, 이하 “입장권등을 판매하는 자”라 한다)의 동의를 받지 아니한 자가 상습 또는 영업으로 다른 사람에게 자신이 구입한 가격을 넘는 금액으로 입장권등을 판매하거나 이를 알선하는 행위
② 입장권등을 판매하는 자 또는 「전자상거래 등에서의 소비자보호에 관한 법률」 제2조제4호에 따른 통신판매중개를 업으로 하는 자(이하 “통신판매중개업자”라 한다)는 입장권등의 부정구매 및 부정판매 방지를 위하여 대통령령으로 정하는 필요한 조치를 하여야 한다.
③ 문화체육관광부장관은 입장권등의 부정구매 및 부정판매를 방지하기 위하여 노력하여야 한다.
[전문개정 2026. 2. 27.]', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?lsJoLnkSeq=1025609297', '2026-12-01'),
('PRF', '시행령', '공연법 시행령', '제3조의3제1호가목', '대통령령 제36615호', '2026-08-28', '제3조의3(입장권등의 부정구매 및 부정판매 방지 조치) 법 제4조의2제2항에서 “대통령령으로 정하는 필요한 조치”란 다음 각 호의 구분에 따른 조치를 말한다.
1. 공연의 입장권ㆍ관람권 또는 할인권ㆍ교환권 등(이하 “입장권등”이라 한다)을 판매하거나 그 판매를 위탁받은 자(법 제4조의2제1항제1호에 따른 최초 판매자를 포함하며, 이하 “입장권등을 판매하는 자”라 한다): 다음 각 목의 조치
가. 「정보통신망 이용촉진 및 정보보호 등에 관한 법률」 제2조제1항제1호에 따른 정보통신망(이하 “정보통신망”이라 한다)에서 입장권등을 판매하는 경우 입장권등을 구매하는 자에 대한 본인 확인을 할 것', 'https://www.law.go.kr/법령/공연법시행령/제3조의3', '2026-12-01'),
('DLV', '법률', '식품위생법', '제37조제4항', '법률 제21525호', '2026-10-08', '제37조(영업허가 등) ④ 제36조제1항 각 호에 따른 영업 중 대통령령으로 정하는 영업을 하려는 자는 대통령령으로 정하는 바에 따라 영업 종류별 또는 영업소별로 식품의약품안전처장 또는 특별자치시장ㆍ특별자치도지사ㆍ시장ㆍ군수ㆍ구청장에게 신고하여야 한다. 신고한 사항 중 대통령령으로 정하는 중요한 사항을 변경하거나 폐업할 때에도 또한 같다. <개정 2013. 3. 23., 2016. 2. 3.>', 'https://law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1030102905', '2026-12-01'),
('DLV', '시행규칙', '식품위생법 시행규칙', '제42조제1항', '총리령 제2150호', '2026-09-01', '제42조(영업의 신고 등) ① 법 제37조제4항 전단에 따라 영업신고를 하려는 자는 영업에 필요한 시설을 갖춘 후 별지 제37호서식의 영업신고서(전자문서로 된 신고서를 포함한다)에 다음 각 호의 서류(전자문서를 포함한다)를 첨부하여 영 제25조제1항에 따른 신고관청(이하 “신고관청”이라 한다)에 제출하여야 한다. <개정 2010. 9. 1., 2011. 8. 19., 2012. 1. 17., 2012. 5. 31., 2014. 8. 18., 2014. 10. 13., 2015. 8. 18., 2015. 12. 31., 2016. 6. 30., 2017. 12. 29., 2020. 12. 31., 2021. 12. 30., 2024. 7. 3., 2026. 1. 2.>
1. 교육이수증(법 제41조제2항에 따라 미리 교육을 받은 경우만 해당한다)
2. 제조ㆍ가공하려는 식품의 유형 및 제조방법설명서(영 제21조제2호의 영업만 해당한다)
3. 시설사용계약서(영 제21조제4호의 식품운반업을 하려는 자 중 차고 또는 세차장을 임대할 경우만 해당한다)
4. 「먹는물관리법」에 따른 먹는물 수질검사기관이 발행한 수질검사(시험)성적서(수돗물이 아닌 지하수 등을 먹는 물 또는 식품등의 제조과정이나 식품의 조리ㆍ세척 등에 사용하는 경우만 해당한다)
5. 삭제 <2012. 5. 31.>
6. 유선 및 도선사업 면허증 또는 신고필증(수상구조물로 된 유선장 및 도선장에서 영 제21조제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 및 같은 호 바목의 제과점영업을 하려는 경우만 해당한다)
7. 삭제 <2019. 11. 20.>
8. 식품자동판매기의 종류 및 설치장소가 기재된 서류(2대 이상의 식품자동판매기를 설치하고 일련관리번호를 부여하여 일괄 신고를 하는 경우만 해당한다)
9. 수상레저사업 등록증(수상구조물로 된 수상레저사업장에서 영 제21조제8호가목의 휴게음식점영업 및 같은 호 바목의 제과점영업을 하려는 경우만 해당한다)
10. 「국유재산법 시행규칙」 제14조제3항에 따른 국유재산 사용허가서(군사시설 또는 국유철도의 정거장시설에서 영 제21조제2호의 즉석판매제조ㆍ가공업의 영업, 같은 조 제5호의 식품소분ㆍ판매업의 영업, 같은 조 제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 또는 같은 호 바목의 제과점영업을 하려는 경우만 해당한다)
11. 해당 도시철도사업자와 체결한 도시철도시설 사용계약에 관한 서류(도시철도의 정거장시설에서 영 제21조제2호의 즉석판매제조ㆍ가공업의 영업, 같은 조 제5호의 식품소분ㆍ판매업의 영업, 같은 조 제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 또는 같은 호 바목의 제과점영업을 하려는 경우만 해당한다)
12. 예비군식당 운영계약에 관한 서류(군사시설에서 영 제21조제8호나목의 일반음식점영업을 하려는 경우만 해당한다)
13. 영업장과 연접하는 외부 장소를 영업장으로 사용하려는 경우에는 해당 외부 장소에 대해 정당한 사용 권한이 있음을 증명하는 서류(영 제21조제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 또는 같은 호 바목의 제과점영업을 하려는 자가 해당 외부 장소에서 음식류 등을 제공하는 경우만 해당한다)
14. 「자동차관리법 시행규칙」 별표 1 제1호ㆍ제2호 및 비고 제1호가목에 따른 이동용 음식판매 용도인 소형ㆍ경형화물자동차 또는 같은 표 제2호에 따른 이동용 음식판매 용도인 특수용도형 특수자동차(이하 “음식판매자동차”라 한다)를 사용하여 영 제21조제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 또는 같은 호 바목의 제과점영업을 하려는 경우는 별표 15의2에 따른 서류
15. 「어린이놀이시설 안전관리법」 제12조제1항 및 같은 법 시행령 제7조제4항에 따른 어린이놀이시설 설치검사합격증 또는 「어린이놀이시설 안전관리법」 제12조제2항 및 같은 법 시행령 제8조제5항에 따른 어린이놀이시설 정기시설검사합격증(영 제21조제8호가목, 나목, 마목 또는 바목의 영업을 하려는 경우로서 해당 영업장에 어린이놀이시설을 설치하는 경우만 해당한다)
16. 공유주방 소재지, 면적 등이 기재된 공유주방 사용계약에 관한 서류(영 제21조제9호의 공유주방 운영업자의 공유주방을 사용하는 경우만 해당한다)
17. 「마리나항만의 조성 및 관리 등에 관한 법률 시행규칙」 제22조제5항에 따른 마리나선박 대여업 등록증(「마리나항만의 조성 및 관리 등에 관한 법률」에 따른 마리나선박에서 영 제21조제8호가목, 나목 또는 바목에 따른 영업을 하려는 경우만 해당한다)
② 제1항에 따라 신고서를 제출받은 신고관청은 「전자정부법」 제36조제1항에 따른 행정정보의 공동이용을 통하여 다음 각 호의 서류를 확인하여야 한다. 다만, 신고인이 제3호부터 제7호까지의 확인에 동의하지 아니하는 경우에는 그 사본을 첨부하도록 하여야 한다. <신설 2012. 5. 31., 2014. 8. 18., 2015. 5. 27., 2016. 6. 30., 2018. 12. 31., 2019. 11. 20., 2020. 4. 13., 2026. 1. 2.>
1. 토지이용계획확인서(제1항제10호에 따른 국유재산 사용허가서를 제출한 경우에는 제외한다)
2. 건축물대장 또는 「건축법」 제22조제3항제2호에 따른 건축물의 임시사용 승인서(제1항제10호에 따른 국유재산 사용허가서를 제출한 경우에는 제외한다)
3. 액화석유가스 사용시설완성검사증명서(영 제21조제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 및 같은 호 바목의 제과점영업을 하려는 자 중 「액화석유가스의 안전관리 및 사업법」 제44조제2항에 따라 액화석유가스 사용시설의 완성검사를 받아야 하는 경우만 해당한다)
4. 자동차등록증(음식판매자동차를 사용하여 영 제21조제8호가목의 휴게음식점영업, 같은 호 나목의 일반음식점영업 또는 같은 호 바목의 제과점영업을 하려는 경우만 해당한다)
5. 사업자등록증(「고등교육법」 제2조에 따른 학교에서 해당 학교의 경영자가 음식판매자동차를 사용하여 영 제21조제8호가목의 휴게음식점영업 또는 같은 호 바목의 제과점영업을 하려는 경우만 해당한다)
6. 건강진단결과서(제49조에 따른 건강진단 대상자만 해당한다)
7. 「다중이용업소의 안전관리에 관한 특별법」 제9조제5항에 따라 소방본부장 또는 소방서장이 발급하는 안전시설등 완비증명서(「다중이용업소의 안전관리에 관한 특별법 시행령」 제2조제1호가목에 따른 영업을 하려는 경우만 해당한다)
③ 제1항에도 불구하고 신고한 영업소 외의 다른 장소(제2호의 경우에는 별표 14 제8호가목5)에 따른 장소만 해당한다)에서 1개월의 범위에서 한시적으로 영업을 하려는 자는 다음 각 호의 구분에 따른 서류를 관할 신고관청에 제출해야 한다. <개정 2020. 4. 13.>
1. 영 제21조제2호에 따른 즉석판매제조ㆍ가공업자: 영업신고증 및 자가품질검사 결과서(자가품질검사가 필요한 영업만 해당한다)
2. 영 제21조제8호에 따른 휴게음식점영업자, 일반음식점영업자 또는 제과점영업자(음식판매자동차를 사용하여 영업을 하는 경우는 제외한다): 영업신고증
④ 제1항에도 불구하고 음식판매자동차를 사용하는 영 제21조제8호가목의 휴게음식점영업자, 같은 호 나목의 일반음식점영업자 또는 같은 호 바목의 제과점영업자가 신고한 영업소의 소재지 외의 장소에서 해당 영업을 하려는 경우에는 영업을 하려는 지역의 관할 행정관청에 영업신고증 및 별표 15의2에 따른 서류(전자문서를 포함한다)를 제출하여야 한다. <신설 2016. 7. 12., 2026. 1. 2.>
⑤ 제4항에 따라 영업신고증 및 서류를 제출받은 관할 행정관청은 지체 없이 제출된 영업신고증의 뒷면에 제출일 및 새로운 영업소의 소재지를 적어 발급하고 그 사실을 신고관청에 통보하여야 하며, 신고관청은 통보받은 내용을 영업신고 관리대장에 작성ㆍ보관하거나 전산망에 입력하여 관리하여야 한다. <신설 2016. 7. 12.>
⑥ 제1항에 따른 영업신고를 할 경우 같은 사람이 같은 시설 안에서 영 제21조제5호나목의 식품판매업 중 식용얼음판매업, 식품자동판매기영업 및 기타 식품판매업을 하려는 경우에도 영업별로 각각 영업신고를 하여야 한다. <개정 2011. 4. 7., 2012. 5. 31., 2016. 7. 12.>
⑦ 제1항에 따른 식품자동판매기영업을 신고할 때 같은 특별자치시ㆍ시(제주특별자치도의 경우에는 행정시를 말한다)ㆍ군ㆍ구(자치구를 말한다)에서 식품자동판매기를 2대 이상 설치하여 영업을 하려는 경우에는 해당 식품자동판매기에 일련관리번호를 부여하여 일괄 신고를 할 수 있다. <개정 2011. 4. 7., 2012. 5. 31., 2016. 7. 12., 2016. 8. 4.>
⑧ 제1항에 따라 신고를 받은 신고관청은 지체 없이 영 제21조제2호 및 제7호의 영업의 경우에는 별지 제38호서식의 영업신고증을 발급하고, 영 제21조제4호ㆍ제5호ㆍ제6호나목 및 제8호가목ㆍ나목ㆍ마목 및 바목의 영업의 경우에는 별지 제39호서식의 영업신고증을 발급하여야 한다. <개정 2011. 4. 7., 2012. 5. 31., 2015. 8. 18., 2016. 7. 12.>
⑨ 제8항에 따라 신고증을 발급한 신고관청은 영 제21조제2호, 제4호, 제5호, 제6호나목 및 제7호의 영업의 경우에는 별지 제33호서식의 영업신고 관리대장을, 영 제21조제8호가목ㆍ나목ㆍ마목 및 바목의 영업의 경우에는 별지 제34호서식의 영업신고 관리대장을 각각 작성ㆍ보관하거나 같은 서식으로 전산망에 입력하여 관리하여야 한다. <개정 2011. 4. 7., 2012. 5. 31., 2015. 8. 18., 2016. 7. 12.>
⑩ 제1항에 따라 신고를 받은 신고관청은 해당 영업소의 시설에 대한 확인이 필요한 경우에는 신고증 발급 후 15일 이내에 신고받은 사항을 확인하여야 한다. 다만, 영 제21조제8호의 식품접객업 영업신고를 받은 경우에는 반드시 1개월 이내에 해당 영업소의 시설에 대하여 신고받은 사항을 확인하여야 한다. <개정 2011. 4. 7., 2011. 8. 19., 2012. 5. 31., 2016. 7. 12.>
⑪ 영업자가 신고증을 잃어버렸거나 헐어 못 쓰게 되어 신고증을 재발급받으려는 경우에는 별지 제35호서식의 재발급신청서에 신고증(신고증이 헐어 못 쓰게 되어 재발급을 신청하는 경우만 해당한다)을 첨부하여 신고관청에 신청하여야 한다. <개정 2011. 4. 7., 2012. 5. 31., 2012. 6. 29., 2016. 7. 12.>
1. 삭제 <2011. 4. 7.>
2. 삭제 <2011. 4. 7.>', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1034432135', '2026-12-01'),
('DLV', '법률', '생활물류서비스산업발전법', '제17조제1항·제4항', '법률 제21410호', '2026-08-28', '제17조(소화물배송대행서비스사업자인증) ① 국토교통부장관은 안전하고 편리한 소화물배송대행서비스를 제공하는 자에 대하여 소화물배송대행서비스사업자인증(이하 “인증”이라 한다)을 할 수 있다.
② 인증을 받으려는 자는 대통령령으로 정하는 바에 따라 국토교통부장관에게 신청하여야 한다.
③ 인증을 받은 자는 대통령령으로 정하는 바에 따라 인증표시(이하 “인증표시”라 한다)를 할 수 있다.
④ 인증을 받지 아니한 자는 인증표시 또는 이와 유사한 표시를 하여서는 아니 된다.
⑤ 국토교통부장관은 인증을 받은 자에 대하여 제23조에 따른 행정적ㆍ재정적 지원 등을 우선적으로 할 수 있다.
⑥ 제1항부터 제5항까지의 규정에 따른 인증의 대상, 기준 및 절차 등에 관하여 필요한 사항은 대통령령으로 정한다.', 'https://law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1033441103', '2026-12-01'),
('DLV', '법률', '생활물류서비스산업발전법', '제34조제1항·제2항', '법률 제21410호', '2026-08-28', '제34조(부당한 이익의 수취 및 제공 금지) ① 생활물류서비스사업자, 영업점 또는 생활물류서비스종사자가 아닌 자는 소비자가 생활물류서비스의 대가로 지급하는 금액의 전부 또는 일부를 부당하게 수취하여서는 아니 된다.
② 생활물류서비스사업자, 영업점 또는 생활물류서비스종사자는 서비스의 대가로 받은 금액의 전부 또는 일부에 해당하는 금액을 화물의 배송을 요청한 자, 화물의 운송 위탁계약이나 근로계약 등의 상대방인 생활물류서비스사업자 또는 영업점에 부당하게 되돌려주는 행위를 하여서는 아니 된다.
③ 제1항 및 제2항에 따라 부당하게 이익을 수취하거나 되돌려주는 행위의 유형 및 기준은 대통령령으로 정한다.', 'https://law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1024502901', '2026-12-01'),

-- 2026-12-01 추가 COMMON: 소비자 대상 온라인 거래에서 5개 업종의 금액·결제·이행 증빙 판단에 함께 적용.
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제6조제1항', '법률 제21312호', '2026-07-21', '제6조(거래기록의 보존 등) ① 사업자는 전자상거래 및 통신판매에서의 표시ㆍ광고, 계약내용 및 그 이행 등 거래에 관한 기록을 상당한 기간 보존하여야 한다. 이 경우 소비자가 쉽게 거래기록을 열람ㆍ보존할 수 있는 방법을 제공하여야 한다.
[전문개정 2012. 2. 17.]', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1031806293', '2026-12-01'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제8조제2항·제3항', '법률 제21312호', '2026-07-21', '제8조(전자적 대금지급의 신뢰 확보) ① 사업자가 대통령령으로 정하는 전자적 수단에 의한 거래대금의 지급(이하 “전자적 대금지급”이라 한다)방법을 이용하는 경우 사업자와 전자결제수단 발행자, 전자결제서비스 제공자 등 대통령령으로 정하는 전자적 대금지급 관련자(이하 “전자결제업자등”이라 한다)는 관련 정보의 보안 유지에 필요한 조치를 하여야 한다.
② 사업자와 전자결제업자등은 전자적 대금지급이 이루어지는 경우 소비자의 청약의사가 진정한 의사 표시에 의한 것인지를 확인하기 위하여 다음 각 호의 사항에 대하여 명확히 고지하고, 고지한 사항에 대한 소비자의 확인절차를 대통령령으로 정하는 바에 따라 마련하여야 한다.
1. 재화등의 내용 및 종류
2. 재화등의 가격
3. 용역의 제공기간
③ 사업자와 전자결제업자등은 전자적 대금지급이 이루어진 경우에는 전자문서의 송신 등 총리령으로 정하는 방법으로 소비자에게 그 사실을 알리고, 언제든지 소비자가 전자적 대금지급과 관련한 자료를 열람할 수 있게 하여야 한다.
④ 사이버몰에서 사용되는 전자적 대금지급 방법으로서 재화등을 구입ㆍ이용하기 위하여 미리 대가를 지불하는 방식의 결제수단의 발행자는 총리령으로 정하는 바에 따라 그 결제수단의 신뢰도 확인과 관련된 사항, 사용상의 제한이나 그 밖의 주의 사항 등을 표시하거나 고지하여야 한다.
⑤ 사업자와 소비자 사이에 전자적 대금지급과 관련하여 다툼이 있는 경우 전자결제업자등은 대금지급 관련 정보의 열람을 허용하는 등 대통령령으로 정하는 바에 따라 그 분쟁의 해결에 협조하여야 한다.
[전문개정 2012. 2. 17.]', 'https://law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029561839', '2026-12-01'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제13조제2항제1호·제3호부터 제6호까지', '법률 제21312호', '2026-07-21', '제13조(신원 및 거래조건에 대한 정보의 제공) ① 통신판매업자가 재화등의 거래에 관한 청약을 받을 목적으로 표시ㆍ광고를 할 때에는 그 표시ㆍ광고에 다음 각 호의 사항을 포함하여야 한다. <개정 2016. 3. 29.>
1. 상호 및 대표자 성명
2. 주소ㆍ전화번호ㆍ전자우편주소
3. 제12조에 따라 공정거래위원회 또는 특별자치시장ㆍ특별자치도지사ㆍ시장ㆍ군수ㆍ구청장에게 한 신고의 신고번호와 그 신고를 받은 기관의 이름 등 신고를 확인할 수 있는 사항
② 통신판매업자는 소비자가 계약체결 전에 재화등에 대한 거래조건을 정확하게 이해하고 실수나 착오 없이 거래할 수 있도록 다음 각 호의 사항을 적절한 방법으로 표시ㆍ광고하거나 고지하여야 하며, 계약이 체결되면 계약자에게 다음 각 호의 사항이 기재된 계약내용에 관한 서면을 재화등을 공급할 때까지 교부하여야 한다. 다만, 계약자의 권리를 침해하지 아니하는 범위에서 대통령령으로 정하는 사유가 있는 경우에는 계약자를 갈음하여 재화등을 공급받는 자에게 계약내용에 관한 서면을 교부할 수 있다.
1. 재화등의 공급자 및 판매자의 상호, 대표자의 성명ㆍ주소 및 전화번호 등
2. 재화등의 명칭ㆍ종류 및 내용
2의2. 재화등의 정보에 관한 사항. 이 경우 제품에 표시된 기재로 계약내용에 관한 서면에의 기재를 갈음할 수 있다.
3. 재화등의 가격(가격이 결정되어 있지 아니한 경우에는 가격을 결정하는 구체적인 방법)과 그 지급방법 및 지급시기
4. 재화등의 공급방법 및 공급시기
5. 청약의 철회 및 계약의 해제(이하 “청약철회등”이라 한다)의 기한ㆍ행사방법 및 효과에 관한 사항(청약철회등의 권리를 행사하는 데에 필요한 서식을 포함한다)
6. 재화등의 교환ㆍ반품ㆍ보증과 그 대금 환불 및 환불의 지연에 따른 배상금 지급의 조건ㆍ절차
7. 전자매체로 공급할 수 있는 재화등의 전송ㆍ설치 등을 할 때 필요한 기술적 사항
8. 소비자피해보상의 처리, 재화등에 대한 불만 처리 및 소비자와 사업자 사이의 분쟁 처리에 관한 사항
9. 거래에 관한 약관(그 약관의 내용을 확인할 수 있는 방법을 포함한다)
10. 소비자가 구매의 안전을 위하여 원하는 경우에는 재화등을 공급받을 때까지 대통령령으로 정하는 제3자에게 그 재화등의 결제대금을 예치하는 것(이하 “결제대금예치”라 한다)의 이용을 선택할 수 있다는 사항 또는 통신판매업자의 제24조제1항에 따른 소비자피해보상보험계약등의 체결을 선택할 수 있다는 사항(제15조제1항에 따른 선지급식 통신판매의 경우에만 해당하며, 제24조제3항에 각 호의 어느 하나에 해당하는 거래를 하는 경우는 제외한다)
11. 그 밖에 소비자의 구매 여부 판단에 영향을 주는 거래조건 또는 소비자피해의 구제에 필요한 사항으로서 대통령령으로 정하는 사항
③ 통신판매업자는 미성년자와 재화등의 거래에 관한 계약을 체결할 때에는 법정대리인이 그 계약에 동의하지 아니하면 미성년자 본인 또는 법정대리인이 그 계약을 취소할 수 있다는 내용을 미성년자에게 고지하여야 한다.
[전문개정 2012. 2. 17.]', 'https://law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029561825', '2026-12-01'),
('COMMON', '법률', '전자상거래 등에서의 소비자보호에 관한 법률', '제21조의2제1항제1호', '법률 제21312호', '2026-07-21', '제21조의2(온라인 인터페이스 운영에 있어서 금지되는 행위) ① 전자상거래를 하는 사업자 또는 통신판매업자는 온라인 인터페이스(웹사이트 또는 모바일 앱 등의 소프트웨어로서 소비자와 사업자 사이의 매개체를 말한다. 이하 같다)를 운영하는 경우 다음 각 호의 어느 하나에 해당하는 행위를 하여서는 아니 된다.
1. 사이버몰을 통하여 소비자에게 재화등의 가격을 알리는 표시ㆍ광고의 첫 화면에서 소비자가 그 재화등을 구매ㆍ이용하기 위하여 필수적으로 지급하여야 하는 총금액(재화등의 가격 외에 재화등의 제공을 위하여 필수적으로 수반되는 비용까지 포함한 것을 말한다. 이하 같다) 중 일부 금액만을 표시ㆍ광고하는 방법으로 소비자를 유인하거나 소비자와 거래하는 행위. 다만, 총금액을 표시ㆍ광고할 수 없는 정당한 사유가 있고 그 사유를 총리령으로 정하는 바에 따라 소비자에게 알린 경우는 제외한다.
2. 재화등의 구매ㆍ이용, 회원가입, 계약체결 등이 진행되는 중에 소비자에게 다른 재화등의 구매ㆍ이용, 회원가입, 계약체결 등에 관한 청약의사가 있는지 여부를 묻는 선택항목을 제공하는 경우 소비자가 직접 청약의사 여부를 선택하기 전에 미리 청약의사가 있다는 표시를 하여 선택항목을 제공하는 방법으로 소비자의 다른 재화등의 거래에 관한 청약을 유인하는 행위
3. 소비자에게 재화등의 구매ㆍ이용, 회원가입, 계약체결 또는 구매취소, 회원탈퇴, 계약해지(이하 “구매등”이라 한다)에 관한 선택항목을 제시하는 경우 그 선택항목들 사이에 크기ㆍ모양ㆍ색깔 등 시각적으로 현저한 차이를 두어 표시하는 행위로서 다음 각 목의 어느 하나에 해당하는 경우
가. 소비자가 특정 항목만을 선택할 수 있는 것처럼 잘못 알게 할 우려가 있는 행위
나. 소비자가 구매등을 하기 위한 조건으로서 특정 항목을 반드시 선택하여야만 하는 것으로 잘못 알게 할 우려가 있는 행위
4. 정당한 사유 없이 다음 각 목의 어느 하나에 해당하는 방법으로 소비자의 구매취소, 회원탈퇴, 계약해지 등을 방해하는 행위
가. 재화등의 구매, 회원가입, 계약체결 등의 절차보다 그 취소, 탈퇴, 해지 등의 절차를 복잡하게 설계하는 방법
나. 재화등의 구매, 회원가입, 계약체결 등의 방법과는 다른 방법으로만 그 취소, 탈퇴, 해지 등을 할 수 있도록 제한하는 방법
5. 소비자가 이미 선택ㆍ결정한 내용에 관하여 그 선택ㆍ결정을 변경할 것을 팝업창 등을 통하여 반복적으로 요구하는 방법으로 소비자의 자유로운 의사결정을 방해하는 행위. 다만, 그 선택ㆍ결정의 변경을 요구할 때 소비자가 대통령령으로 정하는 기간 이상 동안 그러한 요구를 받지 아니하도록 선택할 수 있게 한 경우는 제외한다.
② 공정거래위원회는 제1항에 해당하는 행위의 예방 및 소비자보호를 위하여 사업자의 자율적 준수를 유도하기 위한 지침을 관련 분야의 거래당사자, 기관 및 단체의 의견을 들어 정할 수 있다.
[본조신설 2024. 2. 13.]', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1027063777', '2026-12-01'),

-- 2026-12-01 추가: 수수료·이행·인도에 관한 조건부 근거. 위임/중개/생활물류 서비스의 법적 관계가 확인된 때에만 적용.
('COMMON', '법률', '민법', '제684조제1항', '법률 제21454호', '2026-03-17', '제684조(수임인의 취득물 등의 인도, 이전의무) ①수임인은 위임사무의 처리로 인하여 받은 금전 기타의 물건 및 그 수취한 과실을 위임인에게 인도하여야 한다.
②수임인이 위임인을 위하여 자기의 명의로 취득한 권리는 위임인에게 이전하여야 한다.', 'https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1026990955', '2026-12-01'),
('COMMON', '법률', '민법', '제686조제1항·제2항', '법률 제21454호', '2026-03-17', '제686조(수임인의 보수청구권) ①수임인은 특별한 약정이 없으면 위임인에 대하여 보수를 청구하지 못한다.
②수임인이 보수를 받을 경우에는 위임사무를 완료한 후가 아니면 이를 청구하지 못한다. 그러나 기간으로 보수를 정한 때에는 그 기간이 경과한 후에 이를 청구할 수 있다.
③수임인이 위임사무를 처리하는 중에 수임인의 책임없는 사유로 인하여 위임이 종료된 때에는 수임인은 이미 처리한 사무의 비율에 따른 보수를 청구할 수 있다.', 'https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1011651995', '2026-12-01'),
('PRF', '시행규칙', '공연법 시행규칙', '제2조제4호·제7호부터 제9호까지', '문화체육관광부령 제644호', '2026-07-30', '제2조(공연정보) 「공연법」(이하 “법”이라 한다) 제4조제2항에서 “문화체육관광부령으로 정하는 공연 관련 정보”란 다음 각 호의 정보를 말한다.
1. 공연의 명칭 및 종류
2. 공연의 기간 및 장소
3. 공연 시간
4. 공연 예매 및 결제 금액
5. 공연의 관람자 수
6. 공연의 관람 가능 연령
7. 공연의 출연진, 제작진, 기획사 및 제작사
8. 공연 좌석 등급과 요금
9. 공연의 입장권 판매처
10. 공연 관련 안내 사항
[본조신설 2019. 6. 25.]', 'https://law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lspttninfSeq=151655', '2026-12-01'),
('DLV', '법률', '생활물류서비스산업발전법', '제33조제1항', '법률 제21410호', '2026-08-28', '제33조(서비스약관) ① 생활물류서비스사업자는 생활물류서비스에 관한 약관(이하 “서비스약관”이라 한다)을 정하여 국토교통부장관에게 신고하여야 한다. 이를 변경하려는 때에도 또한 같다.', 'https://www.law.go.kr/LSW/lsInfoP.do?efYd=20260828&lsiSeq=283715', '2026-12-01'),
('DLV', '시행령', '생활물류서비스산업발전법 시행령', '제30조제1항제3호부터 제6호까지', '대통령령 제36375호', '2026-06-03', '제30조(서비스약관의 신고 등) ① 법 제33조제1항에 따른 생활물류서비스에 관한 약관(이하 “서비스약관”이라 한다)에는 다음 각 호의 사항이 포함되어야 한다.
1. 사업의 종류
2. 생활물류서비스사업자 및 소비자의 의무
3. 운임의 청구에 관한 사항
4. 운송장에 관한 사항
5. 운송물의 인도 및 처분 등 취급에 관한 사항
6. 손해배상 및 면책에 관한 사항', 'https://www.law.go.kr/lsInfoP.do?efYd=20260603&lsiSeq=286649', '2026-12-01');

-- 적재 전 조사 범위와 DB의 기존 행 수를 확인합니다. COMMON은 각 업종에 합산하지 않습니다.
SELECT category, COUNT(*) AS staged_rows
FROM bank_settlement_db.safe_law_seed_stage GROUP BY category ORDER BY category;
SELECT category, COUNT(*) AS existing_rows
FROM bank_settlement_db.law
WHERE category IN ('COMMON','ACC','AIR','PHM','TRV','PRF','DLV')
GROUP BY category ORDER BY category;

START TRANSACTION;
-- 기존 적재본의 별표 9건만 안전하게 전처리본으로 갱신합니다.
-- 원본 SHA-256 및 시행일/출처/확인일 일치 필수. 다른 데이터 또는 담당자가 수정한 내용은 덮어쓰지 않습니다.
-- law_id, 업종, 법령명, 조항, 버전, 시행일, URL, 확인일은 변경하지 않습니다.
UPDATE bank_settlement_db.law l
JOIN bank_settlement_db.safe_law_seed_stage s ON l.category = s.category AND l.law_type = s.law_type AND l.law_name = s.law_name AND l.provision = s.provision AND l.version_label = s.version_label
SET l.source_text = s.source_text
WHERE l.effective_from = s.effective_from
  AND BINARY l.source_url = BINARY s.source_url
  AND (l.verified_at <=> s.verified_at)
  AND BINARY l.source_text <> BINARY s.source_text
  AND SHA2(l.source_text, 256) = CASE
    WHEN s.category = 'ACC' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 숙박업 성수기·비수기·천재지변' THEN 'db08509afaa9a6ace4b338e740b159dd3362636b2468d9bee96c2728c13eb082'
    WHEN s.category = 'ACC' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 숙박업 감염병' THEN 'ded9ca39917d886926ed29686c2b29a54d21e7c2ca290e6f2bb5539b064d697d'
    WHEN s.category = 'ACC' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 휴양콘도미니엄업' THEN '1fcb4b6dbc86a12f445225fb3b1c7de48e945cbbc55ad93f6028f970a13204eb'
    WHEN s.category = 'AIR' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 항공 국내여객' THEN '5aebadec4f16bcd2dc98b58f766d1b74fbe216285702f26ef6e467678b0c3fb1'
    WHEN s.category = 'AIR' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 항공 국제여객' THEN '79b5a81f46382b4c7a15b81c80ed9406265408b271f9774fb30ec2016884cf98'
    WHEN s.category = 'TRV' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 국내여행' THEN '1639b745917d46fcac150d92b47b6fcc5c12e0ff8f34214d8201abe40e37ff41'
    WHEN s.category = 'TRV' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 국외여행' THEN '5e704c346c12f452489f68c32ff69e502cf2176718018b267aa3596a408516e8'
    WHEN s.category = 'PRF' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 공연업(영화 및 비디오물 상영업 제외)' THEN '42ba419295d753328d508ec48a29a9e4be8030e2cfe0c6625af279aa97ba288b'
    WHEN s.category = 'PRF' AND s.law_name = '소비자분쟁해결기준' AND s.provision = '별표 2 영화관람' THEN '9dca0d03174dc832652615e734a8ab49ae25f245f04164df0581b6d90bd71613'
    ELSE NULL END;
SET @safe_law_updated = ROW_COUNT();
SELECT l.law_id, s.category, s.law_name, s.provision, s.version_label,
       l.effective_from AS existing_effective_from, s.effective_from AS seed_effective_from,
       SHA2(l.source_text,256) AS existing_text_hash, SHA2(s.source_text,256) AS seed_text_hash,
       l.source_url AS existing_url, s.source_url AS seed_url
FROM bank_settlement_db.safe_law_seed_stage s JOIN bank_settlement_db.law l ON l.category = s.category AND l.law_type = s.law_type AND l.law_name = s.law_name AND l.provision = s.provision AND l.version_label = s.version_label
WHERE l.effective_from <> s.effective_from OR BINARY l.source_text <> BINARY s.source_text OR BINARY l.source_url <> BINARY s.source_url;

INSERT INTO bank_settlement_db.law (category, law_type, law_name, provision, version_label, effective_from, source_text, source_url, verified_at)
SELECT s.category, s.law_type, s.law_name, s.provision, s.version_label, s.effective_from, s.source_text, s.source_url, s.verified_at
FROM bank_settlement_db.safe_law_seed_stage s
WHERE NOT EXISTS (SELECT 1 FROM bank_settlement_db.law l WHERE l.category = s.category AND l.law_type = s.law_type AND l.law_name = s.law_name AND l.provision = s.provision AND l.version_label = s.version_label);
SET @safe_law_inserted = ROW_COUNT();
COMMIT;
SELECT @safe_law_inserted AS inserted_rows,
       @safe_law_updated AS updated_rows,
       SUM(l.law_id IS NULL) AS missing_keys,
       SUM(CASE WHEN l.effective_from <> s.effective_from OR BINARY l.source_text <> BINARY s.source_text OR BINARY l.source_url <> BINARY s.source_url THEN 1 ELSE 0 END) AS unchanged_conflicts,
       CASE WHEN SUM(l.law_id IS NULL) > 0 THEN 'MISSING_KEYS'
            WHEN SUM(CASE WHEN l.effective_from <> s.effective_from OR BINARY l.source_text <> BINARY s.source_text OR BINARY l.source_url <> BINARY s.source_url THEN 1 ELSE 0 END) > 0 THEN 'REVIEW_CONFLICTS'
            ELSE 'MATCHED' END AS validation_status
FROM bank_settlement_db.safe_law_seed_stage s LEFT JOIN bank_settlement_db.law l ON l.category = s.category AND l.law_type = s.law_type AND l.law_name = s.law_name AND l.provision = s.provision AND l.version_label = s.version_label;
SELECT s.category, COUNT(*) AS staged_rows, SUM(l.law_id IS NOT NULL) AS matched_rows,
       SUM(l.law_id IS NULL) AS missing_rows,
       SUM(CASE WHEN l.law_id IS NOT NULL AND
         (l.effective_from <> s.effective_from OR BINARY l.source_text <> BINARY s.source_text OR BINARY l.source_url <> BINARY s.source_url)
         THEN 1 ELSE 0 END) AS conflict_rows
FROM bank_settlement_db.safe_law_seed_stage s
LEFT JOIN bank_settlement_db.law l ON l.category = s.category AND l.law_type = s.law_type
  AND l.law_name = s.law_name AND l.provision = s.provision AND l.version_label = s.version_label
GROUP BY s.category ORDER BY s.category;
DROP TEMPORARY TABLE bank_settlement_db.safe_law_seed_stage;



-- 항공·의약품 전용 목데이터. 다른 4개 업종에는 템플릿을 만들지 않는다.
-- 02 마스터와 변경하지 않은 04 법령 SQL 이후 실행한다. 신규 빈 개발 DB용.
-- fee_policy.rate/min/max는 퍼센트(7=7%), 계약 fee_bps는 rate*100.
-- confirm_rule: trigger_source(PG/PLATFORM), event, days(달력일 경과).
-- settlement_cycle: payout_days, day_basis(CALENDAR_DAY/BUSINESS_DAY),
-- payout_time(KST), timezone, holiday_dates. qualified_at의 KST 날짜 다음 날부터 N일을 센다.
-- N=0은 해당 날짜의 지정 시각이며 영업일은 주말과 holiday_dates를 제외한다.
-- refund_policy/hold_policy는 저장·제공 전용. 계산에 적용하지 않는다.
-- 환불의 days/fee_rate_percent는 표시 예시이며 실제 환불액 계산에 사용하지 않는다.
-- 요율·일수는 합성 시연 정책이며 법정값이 아니다.
USE bank_settlement_db;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';
START TRANSACTION;

-- 업종 승인본 4건: AIR 결제/탑승 완료, PHM 결제/납품 완료.
INSERT INTO industry_template
(industry_id,version,status,approved_by,approved_at,rejection_reason,
 recipients,fee_policy,confirm_rule,settlement_cycle,refund_policy,custom_fields,law_refs)
SELECT i.industry_id,s.version,'APPROVED',1,'2026-01-02 00:00:00.000',NULL,
 JSON_OBJECT('options',JSON_ARRAY('PLATFORM','MERCHANT'),'selected',JSON_ARRAY('PLATFORM','MERCHANT')),
 JSON_OBJECT('rate',s.rate,'min',0,'max',12,'unit','PERCENT'),
 JSON_OBJECT('trigger_source',s.trigger_source,'event',s.event,'days',s.days),
 JSON_OBJECT('payout_days',s.payout_days,'day_basis',s.day_basis,
             'payout_time',s.payout_time,'timezone','Asia/Seoul','holiday_dates',JSON_ARRAY()),
 JSON_ARRAY(JSON_OBJECT('days',7,'fee_rate_percent',10),
            JSON_OBJECT('days',14,'fee_rate_percent',5),
            JSON_OBJECT('days',21,'fee_rate_percent',0)),
 JSON_ARRAY(),
 -- 기존 법령 ID와 판본을 연결한다. 합성 요율의 법적 근거로 사용하지 않는다.
 (SELECT COALESCE(JSON_ARRAYAGG(JSON_OBJECT('law_id',l.law_id,'provision',l.provision,
                                          'version_label',l.version_label)),JSON_ARRAY())
    FROM law l WHERE l.category=i.industry_code)
FROM industry i
JOIN (
 -- 담당자: 최종관 / 날짜: 2026-12-05
 -- 기능: 팀 규칙(정산은 무조건 서비스 이용 완료 후)에 맞춰 AIR-PAYMENT-V1·PHM-PAYMENT-V1의 시작 기준을
 --       결제 승인(PG PAYMENT_APPROVED)에서 탑승 완료·배송 완료(PLATFORM)로 바꿨습니다. 템플릿 이름·요율·지급 주기는 그대로입니다.
 SELECT 'AIR' code,'AIR-PAYMENT-V1' version,7.0 rate,'PLATFORM' trigger_source,
        'FLIGHT_COMPLETED' event,0 days,3 payout_days,'BUSINESS_DAY' day_basis,'10:00:00' payout_time
 UNION ALL SELECT 'AIR','AIR-FLIGHT-V1',5.0,'PLATFORM','FLIGHT_COMPLETED',0,3,'CALENDAR_DAY','10:00:00'
 UNION ALL SELECT 'PHM','PHM-PAYMENT-V1',8.0,'PLATFORM','DELIVERY_COMPLETED',0,2,'CALENDAR_DAY','14:00:00'
 UNION ALL SELECT 'PHM','PHM-ACCEPTED-V1',6.0,'PLATFORM','DELIVERY_COMPLETED',1,5,'BUSINESS_DAY','15:00:00'
) s ON s.code=i.industry_code;

-- 각 업종에 초안·검토 중·반려 버전 추가. 미승인 버전의 승인자·승인 시각은 NULL.
INSERT INTO industry_template
(industry_id,version,status,approved_by,approved_at,rejection_reason,
 recipients,fee_policy,confirm_rule,settlement_cycle,refund_policy,custom_fields,law_refs)
SELECT t.industry_id,CONCAT(SUBSTRING_INDEX(t.version,'-',1),'-',s.status,'-V2'),s.status,
 NULL,NULL,CASE WHEN s.status='REJECTED' THEN '목데이터: 지급 조건 재검토 필요' ELSE NULL END,
 t.recipients,t.fee_policy,t.confirm_rule,t.settlement_cycle,NULL,t.custom_fields,t.law_refs
FROM industry_template t
CROSS JOIN (SELECT 'DRAFT' status UNION ALL SELECT 'IN_REVIEW' UNION ALL SELECT 'REJECTED') s
WHERE t.version IN ('AIR-PAYMENT-V1','PHM-PAYMENT-V1');

-- 같은 업종의 승인본을 4개 플랫폼으로 상속하고 수수료 수정값을 최종 정책에 병합한다.
INSERT INTO platform_template
(platform_id,industry_template_id,version,status,override_fields,final_fields,hold_policy,
 approved_by,approved_at,rejection_reason,created_at)
SELECT p.platform_id,t.template_id,CONCAT('PLT-',p.platform_id,'-V1'),'APPROVED',
 CASE WHEN p.platform_id IN (1002,1004)
      THEN JSON_OBJECT('fee_policy',JSON_SET(t.fee_policy,'$.rate',
                       CASE p.platform_id WHEN 1002 THEN 4.5 ELSE 5.5 END)) ELSE JSON_OBJECT() END,
 JSON_OBJECT(
   'recipients',JSON_SET(t.recipients,'$.platform_id',p.platform_id,'$.merchant_ids',
      (SELECT JSON_ARRAYAGG(m.merchant_id) FROM merchant m WHERE m.platform_id=p.platform_id)),
   'fee_policy',CASE WHEN p.platform_id IN (1002,1004)
                    THEN JSON_SET(t.fee_policy,'$.rate',CASE p.platform_id WHEN 1002 THEN 4.5 ELSE 5.5 END)
                    ELSE t.fee_policy END,
   'confirm_rule',t.confirm_rule,'settlement_cycle',t.settlement_cycle,
   'refund_policy',t.refund_policy,'custom_fields',t.custom_fields,'law_refs',t.law_refs),
 CASE WHEN p.platform_id IN (1001,1004)
      THEN JSON_OBJECT('enabled',TRUE,'rate_percent',10,'reason','목데이터: 저장·제공용 보류 설정')
      ELSE NULL END,
 1,'2026-01-03 00:00:00.000',NULL,'2026-01-02 00:00:00.000'
FROM platform p
JOIN industry_template t ON t.industry_id=p.industry_id AND t.status='APPROVED'
 AND t.version=CASE p.platform_id WHEN 1001 THEN 'AIR-PAYMENT-V1' WHEN 1002 THEN 'AIR-FLIGHT-V1'
                                WHEN 1003 THEN 'PHM-PAYMENT-V1' WHEN 1004 THEN 'PHM-ACCEPTED-V1' END
WHERE p.platform_id BETWEEN 1001 AND 1004;

-- 플랫폼별 추가 버전 상태 분산. 상속 업종은 승인본으로 고정한다.
INSERT INTO platform_template
(platform_id,industry_template_id,version,status,override_fields,final_fields,hold_policy,
 approved_by,approved_at,rejection_reason,created_at)
SELECT t.platform_id,t.industry_template_id,CONCAT('PLT-',t.platform_id,'-',s.status,'-V2'),s.status,
 t.override_fields,t.final_fields,NULL,NULL,NULL,
 CASE WHEN s.status='REJECTED' THEN '목데이터: 플랫폼 정책 재검토 필요' ELSE NULL END,
 '2026-02-01 00:00:00.000'
FROM platform_template t
CROSS JOIN (SELECT 'DRAFT' status UNION ALL SELECT 'IN_REVIEW' UNION ALL SELECT 'REJECTED') s
WHERE t.status='APPROVED' AND t.platform_id BETWEEN 1001 AND 1004;
COMMIT;


-- 7-2 입점사별 계약 목데이터. 필수 템플릿 FK 때문에 05 템플릿 이후 실행한다.
-- 기본 AIR/PHM 12개 입점사 정책이며, 하단 확장 설정에서 입점사 18개 정책을 추가한다. 나머지 업종은 등록 목록만 제공한다.
-- 각 승인본은 같은 플랫폼의 승인 템플릿에서 값을 복사한다.
-- DRAFT/IN_REVIEW/REJECTED에는 승인자·승인 시각을 넣지 않는다.
-- APPROVED는 입점사별 최대 1건. RETIRED는 이력이며 현재 정책 선택에서 제외한다.
USE bank_settlement_db;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';
START TRANSACTION;

INSERT INTO platform_merchant_contract
(contract_id,platform_id,platform_template_id,contract_version,fee_bps,recipients,
 confirm_rule,settlement_cycle,refund_policy,hold_policy,custom_fields,
 reviewed_by,reviewed_at,created_at,merchant_id,status)
SELECT m.merchant_id,m.platform_id,t.platform_template_id,CONCAT('MOCK-M-',m.merchant_id,'-V1'),
 CAST(ROUND(JSON_UNQUOTE(JSON_EXTRACT(t.final_fields,'$.fee_policy.rate'))*100) AS UNSIGNED),
 JSON_SET(JSON_EXTRACT(t.final_fields,'$.recipients'),'$.merchant_ids',JSON_ARRAY(m.merchant_id)),
 JSON_EXTRACT(t.final_fields,'$.confirm_rule'),JSON_EXTRACT(t.final_fields,'$.settlement_cycle'),
 CASE WHEN MOD(m.merchant_id,2)=1 THEN JSON_EXTRACT(t.final_fields,'$.refund_policy') ELSE NULL END,
 CASE WHEN MOD(m.merchant_id,2)=1 THEN t.hold_policy ELSE NULL END,
 JSON_EXTRACT(t.final_fields,'$.custom_fields'),
 CASE WHEN m.merchant_id IN (10003,10005,10006) THEN NULL ELSE 1 END,
 CASE WHEN m.merchant_id IN (10003,10005,10006) THEN NULL ELSE '2026-01-04 00:00:00.000' END,
 '2026-01-03 00:00:00.000',m.merchant_id,
 CASE m.merchant_id WHEN 10003 THEN 'DRAFT' WHEN 10005 THEN 'IN_REVIEW'
                    WHEN 10006 THEN 'REJECTED' ELSE 'APPROVED' END
FROM merchant m
JOIN platform_template t ON t.platform_id=m.platform_id AND t.version=CONCAT('PLT-',m.platform_id,'-V1')
 AND t.status='APPROVED'
WHERE m.platform_id BETWEEN 1001 AND 1004;

-- 승인 이력 4건. 현재 승인본과 판본을 구분하고 재계산용 참조를 보존할 수 있다.
INSERT INTO platform_merchant_contract
(contract_id,platform_id,platform_template_id,contract_version,fee_bps,recipients,
 confirm_rule,settlement_cycle,refund_policy,hold_policy,custom_fields,
 reviewed_by,reviewed_at,created_at,merchant_id,status)
SELECT c.contract_id+100000,c.platform_id,c.platform_template_id,CONCAT('MOCK-M-',c.merchant_id,'-V0'),
 c.fee_bps,c.recipients,c.confirm_rule,c.settlement_cycle,NULL,NULL,c.custom_fields,
 1,'2026-01-03 12:00:00.000','2026-01-03 01:00:00.000',c.merchant_id,'RETIRED'
FROM platform_merchant_contract c WHERE c.merchant_id IN (10001,10004,10007,10010);

-- 각 플랫폼에 초안·검토·반려 계약 판본을 추가한다. 계산 입력은 모두 채워 둔다.
INSERT INTO platform_merchant_contract
(contract_id,platform_id,platform_template_id,contract_version,fee_bps,recipients,
 confirm_rule,settlement_cycle,refund_policy,hold_policy,custom_fields,
 reviewed_by,reviewed_at,created_at,merchant_id,status)
SELECT c.contract_id+200000+s.n*100000,c.platform_id,c.platform_template_id,
 CONCAT('MOCK-M-',c.merchant_id,'-',s.status,'-V2'),
 c.fee_bps,c.recipients,c.confirm_rule,c.settlement_cycle,NULL,NULL,c.custom_fields,
 NULL,NULL,'2026-02-01 00:00:00.000',c.merchant_id,s.status
FROM platform_merchant_contract c
CROSS JOIN (SELECT 1 n,'DRAFT' status UNION ALL SELECT 2,'IN_REVIEW' UNION ALL SELECT 3,'REJECTED') s
WHERE c.contract_id IN (10001,10004,10007,10010);
COMMIT;


-- 항공·의약 플랫폼 각 3개 및 업종별 2,000건 추가. 모의 데이터, 기존 데이터 유지.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
START TRANSACTION;
-- 신규 플랫폼은 아래 계좌·승인 정책·계약 설정을 완료한 뒤 ACTIVE로 전환한다.
INSERT INTO bank_settlement_db.platform (`platform_id`, `platform_code`, `platform_name`, `industry_id`, `settlement_account_id`, `status`, `created_at`) VALUES
(1013, 'PLT-AIR-003', '구름항공', 1, NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(1014, 'PLT-AIR-004', '새빛에어', 1, NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(1015, 'PLT-AIR-005', '누리항공', 1, NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(1016, 'PLT-PHM-003', '온누리메디', 2, NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(1017, 'PLT-PHM-004', '새봄팜', 2, NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(1018, 'PLT-PHM-005', '바른메디컬', 2, NULL, 'DRAFT', '2024-01-01 00:00:00.000')
ON DUPLICATE KEY UPDATE platform_id = platform_id;
INSERT INTO bank_settlement_db.merchant (`merchant_id`, `platform_id`, `external_merchant_id`, `merchant_code`, `merchant_name`, `settlement_account_id`, `status`, `created_at`) VALUES
(10037, 1013, 'SEL-AIR-003-001', 'MCT-AIR-003-001', '구름항공 1사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10038, 1013, 'SEL-AIR-003-002', 'MCT-AIR-003-002', '구름항공 2사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10039, 1013, 'SEL-AIR-003-003', 'MCT-AIR-003-003', '구름항공 3사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10040, 1014, 'SEL-AIR-004-001', 'MCT-AIR-004-001', '새빛에어 1사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10041, 1014, 'SEL-AIR-004-002', 'MCT-AIR-004-002', '새빛에어 2사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10042, 1014, 'SEL-AIR-004-003', 'MCT-AIR-004-003', '새빛에어 3사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10043, 1015, 'SEL-AIR-005-001', 'MCT-AIR-005-001', '누리항공 1사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10044, 1015, 'SEL-AIR-005-002', 'MCT-AIR-005-002', '누리항공 2사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10045, 1015, 'SEL-AIR-005-003', 'MCT-AIR-005-003', '누리항공 3사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10046, 1016, 'SEL-PHM-003-001', 'MCT-PHM-003-001', '온누리메디 1사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10047, 1016, 'SEL-PHM-003-002', 'MCT-PHM-003-002', '온누리메디 2사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10048, 1016, 'SEL-PHM-003-003', 'MCT-PHM-003-003', '온누리메디 3사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10049, 1017, 'SEL-PHM-004-001', 'MCT-PHM-004-001', '새봄팜 1사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10050, 1017, 'SEL-PHM-004-002', 'MCT-PHM-004-002', '새봄팜 2사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10051, 1017, 'SEL-PHM-004-003', 'MCT-PHM-004-003', '새봄팜 3사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10052, 1018, 'SEL-PHM-005-001', 'MCT-PHM-005-001', '바른메디컬 1사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10053, 1018, 'SEL-PHM-005-002', 'MCT-PHM-005-002', '바른메디컬 2사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000'),
(10054, 1018, 'SEL-PHM-005-003', 'MCT-PHM-005-003', '바른메디컬 3사업부', NULL, 'DRAFT', '2024-01-01 00:00:00.000')
ON DUPLICATE KEY UPDATE merchant_id = merchant_id;
INSERT INTO bank_interface_db.interface_platform (`platform_id`, `pg_id`, `pg_merchant_id`, `fund_account_id`, `policy_version`, `status`, `updated_at`) VALUES
(1013, 'PG-001', 'MID-AIR-003', NULL, 1, 'DRAFT', '2024-01-01 00:00:00.000'),
(1014, 'PG-002', 'MID-AIR-004', NULL, 1, 'DRAFT', '2024-01-01 00:00:00.000'),
(1015, 'PG-001', 'MID-AIR-005', NULL, 1, 'DRAFT', '2024-01-01 00:00:00.000'),
(1016, 'PG-001', 'MID-PHM-003', NULL, 1, 'DRAFT', '2024-01-01 00:00:00.000'),
(1017, 'PG-002', 'MID-PHM-004', NULL, 1, 'DRAFT', '2024-01-01 00:00:00.000'),
(1018, 'PG-001', 'MID-PHM-005', NULL, 1, 'DRAFT', '2024-01-01 00:00:00.000')
ON DUPLICATE KEY UPDATE platform_id = platform_id;
COMMIT;

-- 담당자: 최종관 / 날짜: 2026-12-05
-- 기능: 정산 데이터가 가장 많은 누리항공에 연결된 플랫폼·입점사·전체 권한 로그인 계정 3개를 만듭니다.
INSERT INTO `bank_settlement_db`.`user_account` (`user_id`, `username`, `password_hash`, `role`, `is_active`, `created_at`, `platform_id`, `merchant_id`) VALUES
(2, 'platform_air', '$2y$12$ETBbRBt37d0KBrZp79r/yePIWAeqoH4Uf6Ucm48mJKGV9lvDAIrzu', 'PLATFORM', 1, '2026-01-01 00:00:00.000', 1015, NULL),
(3, 'merchant_air', '$2y$12$n4jHu2h2f1btQelCt2gtj.2CaLREo9fFv4oGtIcKwXX1D2qkU8xKS', 'MERCHANT', 1, '2026-01-01 00:00:00.000', NULL, 10045),
(6, 'super_admin', '$2y$12$x7vZYTIbFIOB9BfphH10euxlo85ZEMK7yVJKd9Y2PbIf4XvzJYCm2', 'SUPER_ADMIN', 1, '2026-01-01 00:00:00.000', 1015, 10045);


-- 담당자: 김다윤 / 날짜: 2026-12-04
-- 기능: 추가 항공·의약 플랫폼 6개와 입점사 18개의 모의 계좌·승인 정책·계약을 구성합니다.
-- 기존 거래·잔액·계약 이력을 보존하며 같은 파일을 재실행해도 중복 생성하지 않습니다.
-- 계좌는 합성 SIM 번호를 기존 AES-256-GCM(nonce|ciphertext|tag) 및 HMAC-SHA256 규격으로 암호화했습니다.
USE bank_settlement_db;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';
START TRANSACTION;
CREATE TEMPORARY TABLE added_platform_policy (
 platform_id BIGINT PRIMARY KEY, source_platform_id BIGINT NOT NULL
);
INSERT INTO added_platform_policy VALUES
 (1013,1001),(1014,1002),(1015,1001),(1016,1003),(1017,1004),(1018,1003);
CREATE TEMPORARY TABLE added_mock_account (
 owner_type VARCHAR(20) NOT NULL, owner_ref VARCHAR(64) NOT NULL,
 account_number VARBINARY(512) NOT NULL, account_number_hmac BINARY(32) NOT NULL,
 PRIMARY KEY(owner_type,owner_ref)
);
INSERT INTO added_mock_account VALUES
('FUND','1013',UNHEX('e70732b689876e1071a4ec3328fe6fb46fa1235d0032a66446be5e83466249578da791443d873af4fd'),UNHEX('b638bb63fa5504596c34ed2f97576db6201fac7a7d15c13270f6f4c29603a7e8')),
('PLATFORM','1013',UNHEX('9bf38a6ced732679d5d34f39d7057306bdee5559235acd2117fbcf374035c4c1ef2ba2541d55909e8e1277b49f'),UNHEX('7c3f3a56850ed6c551cb04d38a240293e9a5e24bee21b59a35838a83da55b524')),
('FUND','1014',UNHEX('efe60433e01d417fb8bc66e3b5aed46c300045a67836d7fdafbe1c6e4cfd64d5a5b98391ea972433d0'),UNHEX('adc1206a861b322b97a7c776e40288a85dc5c84829e6a5060d6e3e721767d94b')),
('PLATFORM','1014',UNHEX('0b82d2048942be89c19e1f4a8a5a2d7670f3e0fe569ea2fe82f22d23a7bd0261e037f54f73499836c23a5d22f5'),UNHEX('9737d7d4df8452428692d73f850e8ed40f207313c131c590962c9a8a49577e1f')),
('FUND','1015',UNHEX('b073f76107a486cf5bebde9f465917dc2d53eda186b9c079f15a0a868212ac7f56312d917f7a7aa14f'),UNHEX('030818553db81167944c268a279dc29667476ca68af9e31856638ea1f2d7a658')),
('PLATFORM','1015',UNHEX('800647887589d336a07ea65672cd1a68d3e541f9743d889c301d53cfda3ec3bf953281b8212785fca5b7185fe2'),UNHEX('28e6aa1ba10fddc3260fc79fd65785b39852de37cce2828b482e3039fcfa5536')),
('FUND','1016',UNHEX('9891565ff41857374e153b627f27d0414764899605ce4f8652bfb0400e69f52e94b5b43ad965f08a61'),UNHEX('8d5c12483a3f1d4562d74dceebbfd34a906b7eb9f11fbcc8373be18a595cac58')),
('PLATFORM','1016',UNHEX('fa871a5a19a0a1db9bfa2ccab5551a876afc42757df8072a1b799aa7b4e5e4649d0ea03edc50265d3ed3302e15'),UNHEX('dade57c72cef3e7d6fc7a22c95bda438807160eaf38f940dbefebde91ee86d3a')),
('FUND','1017',UNHEX('7e19c864aa2ece0b5bb7a7323680559e5e94d4869337b6d014f4cd3a8fe167692579103d8c65ec4749'),UNHEX('bef3b82a9ebe7f3e587d3f6666a768ea1877440f834854ba895e92e533b8807d')),
('PLATFORM','1017',UNHEX('b6197e037ecada592a8c60a6aa7ef59c348b2c863b9bdc9119d03b44226e180c1f3dfe8881d43b515026cc694b'),UNHEX('7e53f241fe56ad45dd7001a3c099c847de6beb80e8a0b8a781437a98c4310aed')),
('FUND','1018',UNHEX('2bc1f21d97c280dd27eb74e26c3ad529088e2a6787c32d7c74734f816ccc4660db6e0b2b8486761ad9'),UNHEX('bfcf46b12e6fb8c0c62470f79decf82484481fe6f7844f170e361ab86c4dda7a')),
('PLATFORM','1018',UNHEX('9c087db8e0e48b64bab729fb0a2cb7d571818a0ef5145b735dc1f533626911509ca8ad01aa7bd22497ec111fa0'),UNHEX('8348a63e600176fa146640ab49b0760634b523d3da840368be26c5f02430b1bf')),
('MERCHANT','10037',UNHEX('a3414814365082de7f91eb5c1351bbd5d3a2a22b6779f6274e7c6354b1419ead5f0a24c5b7625aede6cb6f4759fe'),UNHEX('c7f4cf738c6068801f7ed88ff39ce76d831f423be1c76c6a9c5c6b24675d383e')),
('MERCHANT','10038',UNHEX('210bddffbd56a0bb92571d041f0e1370b6bd5139d96f2f3c428788a45b87f5c9ff49116e9b95f7d3946d6eecb313'),UNHEX('be4f135730fa07ce17e0b7996d33ce6f8c9414d9f0230af902784cec1767cbcf')),
('MERCHANT','10039',UNHEX('bb5f6f7a610f64ab11a97b058890d516785cafb18c686bd0f104794aa32083f00fafecc2704f26e35083763ec0c6'),UNHEX('b0d13480ce1df711f4403c4f0ace8e207ba16ebc85eed7d6798d49e82c6966da')),
('MERCHANT','10040',UNHEX('eee920e7b4d8387914def464b21a2d6c96f27f9955fc1a4cdf8fe1cadd01145e7909b64b4ef7981cd48ba0354cfc'),UNHEX('eb597a3d6630f078fecf353c8bc1e4948f3fcadb5e7d2da3b320fd2af5912057')),
('MERCHANT','10041',UNHEX('2eb3006ffce0a20f0d4217157e5a5fee6e2ce0d05097eef899f2cc3e0addf201c303deec88abd4590d197f615287'),UNHEX('23eef31692ba350a31612f7fd6c78040f6f164c70949bdc8708ea0aed71e548f')),
('MERCHANT','10042',UNHEX('d723e14ea78be9c50505566394f73abf45acc7ac0ffecf1ade038d547693ca60c1d46d6a72155b7091cc722ba898'),UNHEX('e4bea7a90bd9deedb5da24d2e893af6c34819125563fa813505562c1ea7161de')),
('MERCHANT','10043',UNHEX('b45b15fd459848318ee3c3dd34aad461013eb716cf48632f688ca00445fa508ca7c3a5f13dccf5de10e43fe995fd'),UNHEX('df0fc8bf83f5cdb08dbbede04942f14250d3761202c28b2c259205bfab21fe2d')),
('MERCHANT','10044',UNHEX('07157cc4bc369dd9a86aeab2d24e1f9a02cdbff9ab914cdf0909107266432732b87353620b18be455fa5cb579158'),UNHEX('c87da0b222715de961123d14b32e79c96e7e37350fcbdd3db4d23d8271dadb70')),
('MERCHANT','10045',UNHEX('38dc0dd46fe15c7d746fb78df4c6ec938fe1fa403882ac7da4de8d515e1bce6a6faa4230a8d83242aeaa59bffd84'),UNHEX('34480b58b3183d0cf90ca52a231b982065ef602a2f210918d4d27e2c884aa87a')),
('MERCHANT','10046',UNHEX('077906b6001de0ea53871f29559265d79646e8c74265376e30855f52cf920dc1e902722f2b1189b530f50a523877'),UNHEX('a0869753aca0b927e15f7698a69aa71acbceaeb9b9a694bb18aa46ad3abcc2b8')),
('MERCHANT','10047',UNHEX('9475ea77986b2c4009c0117eb2a565404794918f0d9e80c3a1438262b34468a04711dae0d95d0f59756f6c0e0e7b'),UNHEX('0263bf41fe93d46bb8d060365f13ccda3ae87721e60806fe931aef80f60cadf0')),
('MERCHANT','10048',UNHEX('d8c9b322627112f0b5cc8000261b65c1303cf9be195eb897fd8242c218050f0ebe0008696ffffce1bcf5c05f122e'),UNHEX('f73c8fdf6d2076715629124f579730f65476f96e65b1e97fa73aa145ed017728')),
('MERCHANT','10049',UNHEX('e47562d69e45c9e9290cab7243b19ddd51c61c7eb4d67b784e169cf41b6d01577535ca585786fb0bc78afab0f652'),UNHEX('5d54bf123b52b365001795e50d922130212d782721f7b0936ab70fa09b67994a')),
('MERCHANT','10050',UNHEX('39da856dc6466f418afc189add57cf071789c9ef46cae2feaa78317502fbc262c6bd2344ad3841bc0b9348b00066'),UNHEX('3e47744d182e8846043abd4f33057b3fbb65b3cb390873c6d1cf66231e15c0ea')),
('MERCHANT','10051',UNHEX('be423ab881753c897bf7f8f714791362fd51a58aa902c69889bdc54564af197436c2de198948a4b015ee3d688324'),UNHEX('f27379d23f0c4b4acffd1c469f5f253dfec1d2bd8b08fb221b512737c1f04e4a')),
('MERCHANT','10052',UNHEX('9e369f2f29c0d887b9eb9ceb2976f119bae1790c100fbdfbc8be5180844df99bbac81a63369eaf5e5a5c38f96e38'),UNHEX('76c5dfce285e37a5bfaf0df761e1f2acfaa376cae298beee81e8152148195adb')),
('MERCHANT','10053',UNHEX('cd50ac540ac1c69e27e70f8c4bddbb12fa59bb55660a13974ef7d084f2b4c13a75d2e2c9c6302cace98eba521ebe'),UNHEX('bffc8d6d43927d0f69572f45b8fbcdcdd96526e2e89fe154ff3d035524305e3f')),
('MERCHANT','10054',UNHEX('d48457e90a95389f10352ea763ae11fc33ac3eee4a592ecaccabd5342c2cd41413fb0987207a73a28dcd83a46ff6'),UNHEX('0c1e9b1c2683b6d0ebf05a28d137a9ec843216671aa202c3c25fc6e58351aa76'));

-- 재실행 시 기존 계좌 잔액을 갱신하지 않고 없는 합성 계좌만 추가합니다.
INSERT INTO bank_core_db.core_account
 (owner_type,owner_ref,account_number,account_number_hmac,balance,held_balance,status,updated_at,holder_name)
SELECT s.owner_type,s.owner_ref,s.account_number,s.account_number_hmac,0,0,'ACTIVE','2024-01-01 00:00:00',
 CASE WHEN s.owner_type='FUND' THEN CONCAT('모의 재원 ',p.platform_name)
      WHEN s.owner_type='PLATFORM' THEN p.platform_name ELSE m.merchant_name END
FROM added_mock_account s
LEFT JOIN platform p ON s.owner_type IN ('FUND','PLATFORM') AND s.owner_ref=CAST(p.platform_id AS CHAR)
LEFT JOIN merchant m ON s.owner_type='MERCHANT' AND s.owner_ref=CAST(m.merchant_id AS CHAR)
WHERE NOT EXISTS (SELECT 1 FROM bank_core_db.core_account a
                  WHERE a.owner_type=s.owner_type AND a.owner_ref=s.owner_ref);

INSERT INTO settlement_account
 (owner_type,bank_code,bank_name,account_number,account_holder,is_verified,status,created_at,
  platform_id,merchant_id,core_account_id)
SELECT a.owner_type,'MOCK_BANK','우리은행(모의)',a.account_number,a.holder_name,1,'ACTIVE','2024-01-01 00:00:00',
 CASE WHEN a.owner_type='PLATFORM' THEN CAST(a.owner_ref AS UNSIGNED) END,
 CASE WHEN a.owner_type='MERCHANT' THEN CAST(a.owner_ref AS UNSIGNED) END,a.account_id
FROM bank_core_db.core_account a
JOIN added_mock_account s ON s.owner_type=a.owner_type AND s.owner_ref=a.owner_ref
WHERE a.owner_type IN ('PLATFORM','MERCHANT')
 AND NOT EXISTS (SELECT 1 FROM settlement_account sa WHERE sa.core_account_id=a.account_id);

UPDATE platform p JOIN added_platform_policy n ON n.platform_id=p.platform_id
JOIN settlement_account a ON a.platform_id=p.platform_id AND a.owner_type='PLATFORM'
SET p.settlement_account_id=a.account_id WHERE p.settlement_account_id IS NULL;
UPDATE merchant m JOIN added_platform_policy n ON n.platform_id=m.platform_id
JOIN settlement_account a ON a.merchant_id=m.merchant_id AND a.owner_type='MERCHANT'
SET m.settlement_account_id=a.account_id WHERE m.settlement_account_id IS NULL;
UPDATE bank_interface_db.interface_platform i JOIN added_platform_policy n ON n.platform_id=i.platform_id
JOIN bank_core_db.core_account a ON a.owner_type='FUND' AND a.owner_ref=CAST(i.platform_id AS CHAR)
SET i.fund_account_id=a.account_id WHERE i.fund_account_id IS NULL;

-- 기존 동일 업종 승인 정책의 결제/완료 기준과 수수료를 재사용하고 수취인만 새 플랫폼으로 연결합니다.
INSERT INTO platform_template
 (platform_id,industry_template_id,version,status,override_fields,final_fields,hold_policy,
  approved_by,approved_at,rejection_reason,created_at)
SELECT n.platform_id,t.industry_template_id,CONCAT('PLT-',n.platform_id,'-V1'),'APPROVED',
 t.override_fields,
 JSON_SET(t.final_fields,'$.recipients.platform_id',n.platform_id,'$.recipients.merchant_ids',
          (SELECT JSON_ARRAYAGG(m.merchant_id) FROM merchant m WHERE m.platform_id=n.platform_id)),
 t.hold_policy,t.approved_by,t.approved_at,NULL,t.created_at
FROM added_platform_policy n
JOIN platform_template t ON t.platform_id=n.source_platform_id
 AND t.version=CONCAT('PLT-',n.source_platform_id,'-V1') AND t.status='APPROVED'
WHERE NOT EXISTS (SELECT 1 FROM platform_template existing
 WHERE existing.platform_id=n.platform_id AND existing.version=CONCAT('PLT-',n.platform_id,'-V1'));

INSERT INTO platform_merchant_contract
 (platform_id,platform_template_id,contract_version,fee_bps,recipients,confirm_rule,settlement_cycle,
  refund_policy,hold_policy,custom_fields,reviewed_by,reviewed_at,created_at,merchant_id,status)
SELECT m.platform_id,t.platform_template_id,CONCAT('MOCK-M-',m.merchant_id,'-V1'),
 CAST(ROUND(JSON_UNQUOTE(JSON_EXTRACT(t.final_fields,'$.fee_policy.rate'))*100) AS UNSIGNED),
 JSON_SET(JSON_EXTRACT(t.final_fields,'$.recipients'),'$.merchant_ids',JSON_ARRAY(m.merchant_id)),
 JSON_EXTRACT(t.final_fields,'$.confirm_rule'),JSON_EXTRACT(t.final_fields,'$.settlement_cycle'),
 JSON_EXTRACT(t.final_fields,'$.refund_policy'),t.hold_policy,JSON_EXTRACT(t.final_fields,'$.custom_fields'),
 1,'2026-01-04 00:00:00','2026-01-03 00:00:00',m.merchant_id,'APPROVED'
FROM merchant m JOIN added_platform_policy n ON n.platform_id=m.platform_id
JOIN platform_template t ON t.platform_id=m.platform_id
 AND t.version=CONCAT('PLT-',m.platform_id,'-V1') AND t.status='APPROVED'
WHERE NOT EXISTS (SELECT 1 FROM platform_merchant_contract c
 WHERE c.platform_id=m.platform_id AND c.merchant_id=m.merchant_id
 AND (c.status='APPROVED' OR c.contract_version=CONCAT('MOCK-M-',m.merchant_id,'-V1')));

-- 계좌·정책·계약 연결을 구성한 뒤 추가된 플랫폼과 입점사만 활성화합니다.
UPDATE merchant m JOIN added_platform_policy n ON n.platform_id=m.platform_id
JOIN settlement_account a ON a.account_id=m.settlement_account_id AND a.is_verified=1 AND a.status='ACTIVE'
JOIN platform_merchant_contract c ON c.platform_id=m.platform_id AND c.merchant_id=m.merchant_id AND c.status='APPROVED'
SET m.status='ACTIVE';
UPDATE platform p JOIN added_platform_policy n ON n.platform_id=p.platform_id
JOIN settlement_account a ON a.account_id=p.settlement_account_id AND a.is_verified=1 AND a.status='ACTIVE'
JOIN platform_template t ON t.platform_id=p.platform_id AND t.version=CONCAT('PLT-',p.platform_id,'-V1') AND t.status='APPROVED'
JOIN bank_interface_db.interface_platform i ON i.platform_id=p.platform_id AND i.fund_account_id IS NOT NULL
SET p.status='ACTIVE';
UPDATE bank_interface_db.interface_platform i JOIN added_platform_policy n ON n.platform_id=i.platform_id
JOIN platform p ON p.platform_id=i.platform_id AND p.status='ACTIVE'
SET i.status='ACTIVE';
COMMIT;
DROP TEMPORARY TABLE added_mock_account;
DROP TEMPORARY TABLE added_platform_policy;

-- 담당자: 최종관
-- 날짜: 2026-12-06
-- 기능: 모든 입점사 계약에 개발용 합성 계약서 원문(제1조~제6조)을 넣습니다. 문구는 각 계약의 수수료·확정 기준·지급기한·환불·보류 값에서 만들어 계약 데이터와 어긋나지 않게 하고, AI 대조는 이 원문을 플랫폼 정책과 비교합니다.
USE bank_settlement_db;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
START TRANSACTION;
UPDATE platform_merchant_contract c
JOIN platform p ON p.platform_id = c.platform_id
JOIN merchant m ON m.merchant_id = c.merchant_id
SET c.source_text = CONCAT_WS('\n',
  '우리두리정산 개발용 합성 계약서 (실제 계약 또는 법적 기준 아님)',
  CONCAT('플랫폼: ', p.platform_name, ' (', p.platform_code, ')'),
  CONCAT('계약 적용 대상: ', m.merchant_name, ' (', m.merchant_code, ')'),
  CONCAT('계약 판본: ', c.contract_version),
  CONCAT('적용 시작일: ', DATE_FORMAT(c.created_at, '%Y-%m-%d'), ' (종료일 미정)'),
  CONCAT('제1조 수취 대상: ',
    CASE WHEN JSON_CONTAINS(JSON_EXTRACT(c.recipients, '$.selected'), '"PLATFORM"')
          AND JSON_CONTAINS(JSON_EXTRACT(c.recipients, '$.selected'), '"MERCHANT"')
         THEN CONCAT('정산 원금 중 플랫폼 수수료는 플랫폼에, 나머지는 해당 입점사(', CASE WHEN p.platform_code LIKE 'PLT-PHM-%' THEN '의약품 공급사' ELSE '항공사' END, ')에 지급한다.')
         ELSE CONCAT('정산 원금 전액을 해당 입점사(', CASE WHEN p.platform_code LIKE 'PLT-PHM-%' THEN '의약품 공급사' ELSE '항공사' END, ')에 지급한다.') END),
  CONCAT('제2조 수수료: 정산 기준액의 ',
    TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(c.fee_bps / 100 AS CHAR))), '% (', c.fee_bps,
    'bp, 부가세 포함)를 플랫폼 수수료로 하며 원 미만은 절사한다. PG 수수료와 추가 할인 차감은 0원으로 한다.'),
  CONCAT('제3조 거래 확정: ',
    CASE CAST(JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule, '$.event')) AS CHAR) COLLATE utf8mb4_0900_bin
      WHEN 'FLIGHT_COMPLETED' THEN '플랫폼의 항공편 탑승 완료 통지'
      WHEN 'DELIVERY_COMPLETED' THEN '플랫폼의 의약품 납품 검수 완료 통지'
      WHEN 'PAYMENT_APPROVED' THEN 'PG의 결제 승인 통지'
      ELSE CAST(JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule, '$.event')) AS CHAR) COLLATE utf8mb4_0900_bin END,
    CASE WHEN COALESCE(JSON_EXTRACT(c.confirm_rule, '$.days'), 0) > 0
         THEN CONCAT(' 후 ', CAST(JSON_EXTRACT(c.confirm_rule, '$.days') AS CHAR) COLLATE utf8mb4_0900_bin, '일이 지난 거래를')
         ELSE '가 확인된 거래를' END,
    ' 정산 대상으로 확정한다.'),
  CONCAT('제4조 지급기한: 거래 확정 후 ', CAST(JSON_EXTRACT(c.settlement_cycle, '$.payout_days') AS CHAR) COLLATE utf8mb4_0900_bin,
    CASE WHEN CAST(JSON_UNQUOTE(JSON_EXTRACT(c.settlement_cycle, '$.day_basis')) AS CHAR) COLLATE utf8mb4_0900_bin LIKE 'CALENDAR%' THEN '일(달력일)' ELSE '영업일' END,
    ' 이내에 지급하며 실제 지급 가능 여부는 은행 검증에 따른다.'),
  CONCAT('제5조 취소·환불: ',
    CASE WHEN JSON_TYPE(c.refund_policy) COLLATE utf8mb4_bin = 'ARRAY' AND JSON_LENGTH(c.refund_policy) > 0
         THEN CONCAT('환불 요청 시점에 따라 결제일로부터 ',
           (SELECT GROUP_CONCAT(CONCAT(r.days, '일 이내 수수료 ', r.rate, '%') ORDER BY r.days SEPARATOR ', ')
              FROM JSON_TABLE(c.refund_policy, '$[*]' COLUMNS (days INT PATH '$.days', rate VARCHAR(16) COLLATE utf8mb4_0900_bin PATH '$.fee_rate_percent')) r),
           '를 적용하고, 환불이 승인되면 7영업일 이내에 소비자에게 환급한다. 지급 전 취소 요청은 은행이 심사한다.')
         ELSE '지급 전 전액 취소 요청은 은행이 심사하며, 시점별 취소·환불 수수료는 따로 정하지 않는다. 환불이 승인되면 7영업일 이내에 소비자에게 환급한다.' END),
  CONCAT('제6조 지급보류: ',
    CASE WHEN JSON_EXTRACT(c.hold_policy, '$.enabled') = TRUE
         THEN CONCAT('정산 회차마다 지급액의 ', CAST(COALESCE(JSON_EXTRACT(c.hold_policy, '$.rate_percent'), JSON_EXTRACT(c.hold_policy, '$.hold_rate'), 0) AS CHAR) COLLATE utf8mb4_0900_bin,
           '%를 지급보류하고, 결제 취소·차지백 위험이 해소되면 해제한다.')
         ELSE '정기 지급보류는 두지 않는다. 결제 취소 또는 주문 금액 불일치가 확인된 건만 지급보류하고 사유를 통지한다.' END)
)
WHERE c.source_text IS NULL;
COMMIT;
