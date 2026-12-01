-- 개발용 가상 입력 데이터 | 신규 빈 DB에 1회 실행
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE `pg_db`;
START TRANSACTION;
INSERT INTO `pg_db`.`pg_merchant` (`merchant_key`, `pg_id`, `pg_merchant_id`, `platform_ref`, `platform_code`, `bank_fund_account_ref`) VALUES
(1, 'PG-001', 'MID-AIR-001', 'EXT-AIR-001', 'PLT-AIR-001', 'SIM-FUND-1001'),
(2, 'PG-002', 'MID-AIR-002', 'EXT-AIR-002', 'PLT-AIR-002', 'SIM-FUND-1002'),
(3, 'PG-002', 'MID-PHM-001', 'EXT-PHM-001', 'PLT-PHM-001', 'SIM-FUND-1003'),
(4, 'PG-001', 'MID-PHM-002', 'EXT-PHM-002', 'PLT-PHM-002', 'SIM-FUND-1004'),
(5, 'PG-001', 'MID-ACC-001', 'EXT-ACC-001', 'PLT-ACC-001', 'SIM-FUND-1005'),
(6, 'PG-002', 'MID-ACC-002', 'EXT-ACC-002', 'PLT-ACC-002', 'SIM-FUND-1006'),
(7, 'PG-002', 'MID-PRF-001', 'EXT-PRF-001', 'PLT-PRF-001', 'SIM-FUND-1007'),
(8, 'PG-001', 'MID-PRF-002', 'EXT-PRF-002', 'PLT-PRF-002', 'SIM-FUND-1008'),
(9, 'PG-001', 'MID-TRV-001', 'EXT-TRV-001', 'PLT-TRV-001', 'SIM-FUND-1009'),
(10, 'PG-002', 'MID-TRV-002', 'EXT-TRV-002', 'PLT-TRV-002', 'SIM-FUND-1010'),
(11, 'PG-002', 'MID-DLV-001', 'EXT-DLV-001', 'PLT-DLV-001', 'SIM-FUND-1011'),
(12, 'PG-001', 'MID-DLV-002', 'EXT-DLV-002', 'PLT-DLV-002', 'SIM-FUND-1012');
-- PG-001 -> account_id 1; PG-002 -> account_id 2 (개발용 대응 규칙, 명세서에 pg_id 컬럼 없음).
-- 초기 잔액 0; OPENING_FUND 처리 시 잔액과 거래 이력을 같은 트랜잭션에서 갱신.
INSERT INTO `pg_db`.`pg_funding_account` (`account_id`, `account_number`, `currency`, `balance`, `updated_at`) VALUES
(1, 'SIM-PG-FUND-001', 'KRW', 0, '2026-01-01 00:00:00.000'),
(2, 'SIM-PG-FUND-002', 'KRW', 0, '2026-01-01 00:00:00.000');
COMMIT;
