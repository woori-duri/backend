-- 읽기 전용 검증. bank/pg/platform 초기화 SQL 전체 적재 후 실행한다.
-- 마지막 열 FAIL은 검증 스크립트의 실패로 처리한다. 실제 계좌값·인증값은 출력하지 않는다.
SELECT 'six_industries_in_platform_list' check_name,COUNT(DISTINCT i.industry_code) actual,
 IF(COUNT(DISTINCT i.industry_code)=6,'PASS','FAIL') result
FROM bank_settlement_db.platform p JOIN bank_settlement_db.industry i USING(industry_id);

SELECT 'only_air_phm_templates',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.industry_template t JOIN bank_settlement_db.industry i USING(industry_id)
WHERE i.industry_code NOT IN ('AIR','PHM');

SELECT 'industry_template_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=4,'PASS','FAIL')
FROM bank_settlement_db.industry_template
UNION ALL SELECT 'platform_template_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=4,'PASS','FAIL')
FROM bank_settlement_db.platform_template
UNION ALL SELECT 'contract_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=5,'PASS','FAIL')
FROM bank_settlement_db.platform_merchant_contract
UNION ALL SELECT 'platform_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=3,'PASS','FAIL')
FROM bank_settlement_db.platform
UNION ALL SELECT 'order_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=3,'PASS','FAIL')
FROM platform_db.platform_trade
UNION ALL SELECT 'pg_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=2,'PASS','FAIL')
FROM pg_db.pg_transaction;

SELECT 'industry_policy_structure',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.industry_template
WHERE NOT JSON_SCHEMA_VALID('{"type":"object","required":["rate","min","max","unit"],"properties":{"rate":{"type":"number","minimum":0,"maximum":100},"min":{"type":"number"},"max":{"type":"number"},"unit":{"enum":["PERCENT"]}}}',fee_policy)
 OR NOT JSON_SCHEMA_VALID('{"type":"object","required":["trigger_source","event","days"],"properties":{"trigger_source":{"enum":["PG","PLATFORM"]},"event":{"enum":["PAYMENT_APPROVED","FLIGHT_COMPLETED","DELIVERY_COMPLETED"]},"days":{"type":"integer","minimum":0}}}',confirm_rule)
 OR NOT JSON_SCHEMA_VALID('{"type":"object","required":["payout_days","day_basis","payout_time","timezone","holiday_dates"],"properties":{"payout_days":{"type":"integer","minimum":0},"day_basis":{"enum":["CALENDAR_DAY","BUSINESS_DAY"]},"payout_time":{"type":"string","pattern":"^[0-2][0-9]:[0-5][0-9]:[0-5][0-9]$"},"timezone":{"enum":["Asia/Seoul"]},"holiday_dates":{"type":"array"}}}',settlement_cycle)
 OR CAST(fee_policy->>'$.rate' AS DECIMAL(8,2)) NOT BETWEEN CAST(fee_policy->>'$.min' AS DECIMAL(8,2)) AND CAST(fee_policy->>'$.max' AS DECIMAL(8,2));

SELECT 'law_reference_versions',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.industry_template t
JOIN JSON_TABLE(t.law_refs,'$[*]' COLUMNS(law_id BIGINT PATH '$.law_id',version_label VARCHAR(128) PATH '$.version_label')) j
LEFT JOIN bank_settlement_db.law l ON l.law_id=j.law_id AND l.version_label=j.version_label COLLATE utf8mb4_0900_bin
WHERE l.law_id IS NULL;

SELECT 'approved_platforms_same_industry',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.platform_template t
JOIN bank_settlement_db.platform p USING(platform_id)
JOIN bank_settlement_db.industry_template i ON i.template_id=t.industry_template_id
WHERE i.industry_id<>p.industry_id OR (t.status='APPROVED' AND i.status<>'APPROVED')
 OR NOT (t.final_fields->'$.confirm_rule' <=> i.confirm_rule)
 OR NOT (t.final_fields->'$.settlement_cycle' <=> i.settlement_cycle)
 OR NOT (t.final_fields->'$.custom_fields' <=> i.custom_fields);

SELECT 'platform_policy_merge',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.platform_template t JOIN bank_settlement_db.industry_template i ON i.template_id=t.industry_template_id
WHERE NOT (t.final_fields->'$.fee_policy' <=> COALESCE(t.override_fields->'$.fee_policy',i.fee_policy))
 OR t.final_fields->>'$.recipients.platform_id'<>CAST(t.platform_id AS CHAR)
 OR t.final_fields->>'$.settlement_cycle.payout_time' IS NULL;

SELECT 'platform_recipient_ownership',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.platform_template t
JOIN JSON_TABLE(t.final_fields,'$.recipients.merchant_ids[*]' COLUMNS(merchant_id BIGINT PATH '$')) j
LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id=j.merchant_id AND m.platform_id=t.platform_id
WHERE m.merchant_id IS NULL;

SELECT 'contract_policy_inputs',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.platform_merchant_contract c
JOIN bank_settlement_db.platform_template t ON t.platform_template_id=c.platform_template_id
JOIN bank_settlement_db.merchant m ON m.merchant_id=c.merchant_id
WHERE c.platform_id<>m.platform_id OR c.platform_id<>t.platform_id OR t.status<>'APPROVED'
 OR c.fee_bps IS NULL OR c.recipients IS NULL OR c.confirm_rule IS NULL OR c.settlement_cycle IS NULL OR c.custom_fields IS NULL
 OR NOT(c.confirm_rule <=> t.final_fields->'$.confirm_rule') OR NOT(c.settlement_cycle <=> t.final_fields->'$.settlement_cycle')
 OR c.fee_bps<>ROUND(CAST(t.final_fields->>'$.fee_policy.rate' AS DECIMAL(8,2))*100)
 OR c.recipients->>'$.merchant_ids[0]'<>CAST(c.merchant_id AS CHAR);

SELECT 'one_current_contract_per_merchant',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM (SELECT platform_id,merchant_id FROM bank_settlement_db.platform_merchant_contract
      WHERE status='APPROVED' GROUP BY platform_id,merchant_id HAVING COUNT(*)>1) d;

SELECT 'refund_display_structure',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.industry_template
WHERE refund_policy IS NOT NULL AND NOT JSON_SCHEMA_VALID('{"type":"array","items":{"type":"object","required":["days","fee_rate_percent"],"properties":{"days":{"type":"integer","minimum":0},"fee_rate_percent":{"type":"number","minimum":0,"maximum":100}}}}',refund_policy);

SELECT 'legacy_schedule_values_are_null',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_interface_db.interface_platform
WHERE payout_delay_days IS NOT NULL OR payout_time IS NOT NULL OR holiday_dates IS NOT NULL
 OR payout_day_unit IS NOT NULL OR weekly_terms IS NOT NULL;

SELECT 'bank_platform_pg_mid_fund_links',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_interface_db.interface_platform i
JOIN bank_settlement_db.platform p ON p.platform_id=i.platform_id
LEFT JOIN pg_db.pg_merchant g ON g.platform_code COLLATE utf8mb4_0900_bin=p.platform_code
 AND g.pg_id COLLATE utf8mb4_0900_bin=i.pg_id AND g.pg_merchant_id COLLATE utf8mb4_0900_bin=i.pg_merchant_id
LEFT JOIN bank_core_db.core_account a ON a.account_id=i.fund_account_id
WHERE g.merchant_key IS NULL
 OR (NOT (i.status='DRAFT' AND i.fund_account_id IS NULL)
     AND (a.account_id IS NULL OR a.owner_type<>'FUND' OR a.owner_ref<>CAST(p.platform_id AS CHAR)));

SELECT 'source_bank_merchant_links',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_seller s JOIN platform_db.platform_company p USING(platform_key)
LEFT JOIN bank_settlement_db.platform b ON b.platform_code=p.platform_code COLLATE utf8mb4_0900_bin
LEFT JOIN bank_settlement_db.merchant m ON m.platform_id=b.platform_id AND m.merchant_code=s.merchant_code COLLATE utf8mb4_0900_bin
WHERE m.merchant_id IS NULL OR m.external_merchant_id<>s.merchant_external_id COLLATE utf8mb4_0900_bin;

SELECT 'settlement_account_owner_links',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM bank_settlement_db.settlement_account s
LEFT JOIN bank_core_db.core_account a ON a.account_id=s.core_account_id
WHERE a.account_id IS NULL OR a.owner_type<>s.owner_type
 OR (s.owner_type='PLATFORM' AND a.owner_ref<>CAST(s.platform_id AS CHAR))
 OR (s.owner_type='MERCHANT' AND a.owner_ref<>CAST(s.merchant_id AS CHAR));

SELECT 'registered_account_owner_links',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM (
 SELECT p.platform_id owner_id,'PLATFORM' owner_type,p.settlement_account_id account_id,p.status
 FROM bank_settlement_db.platform p
 UNION ALL SELECT m.merchant_id,'MERCHANT',m.settlement_account_id,m.status FROM bank_settlement_db.merchant m
) r LEFT JOIN bank_settlement_db.settlement_account s ON s.account_id=r.account_id
-- 초안 등록은 계좌가 없을 수 있으며, 등록된 계좌의 소유자는 항상 검증한다.
WHERE NOT (r.status='DRAFT' AND r.account_id IS NULL)
 AND (s.account_id IS NULL OR s.owner_type<>r.owner_type
 OR (r.owner_type='PLATFORM' AND s.platform_id<>r.owner_id)
 OR (r.owner_type='MERCHANT' AND s.merchant_id<>r.owner_id));

SELECT 'source_payment_references',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_trade t
JOIN platform_db.platform_seller s ON s.seller_id=t.seller_id AND s.platform_key=t.platform_key
JOIN platform_db.platform_company c ON c.platform_key=t.platform_key
LEFT JOIN pg_db.pg_transaction p ON p.pg_id=t.pg_id AND p.payment_id=t.pg_payment_id
LEFT JOIN pg_db.pg_merchant g ON g.merchant_key=p.merchant_key
WHERE t.status<>'CREATED' AND (p.transaction_id IS NULL OR p.order_ref<>t.order_id
 OR p.merchant_ref<>s.merchant_code OR g.platform_code<>c.platform_code OR g.pg_merchant_id<>c.pg_merchant_id);

SELECT 'pg_has_corresponding_order',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM pg_db.pg_transaction p LEFT JOIN platform_db.platform_trade t ON t.pg_id=p.pg_id AND t.pg_payment_id=p.payment_id
WHERE t.trade_id IS NULL;

SELECT 'six_industries_in_source_rows',COUNT(DISTINCT p.industry_code),
 IF(COUNT(DISTINCT p.industry_code)=6,'PASS','FAIL')
FROM platform_db.platform_trade t JOIN platform_db.platform_company p USING(platform_key);

SELECT 'intentional_amount_mismatch',COUNT(*),IF(COUNT(*)=1,'PASS','FAIL')
FROM platform_db.platform_trade t JOIN pg_db.pg_transaction p ON p.pg_id=t.pg_id AND p.payment_id=t.pg_payment_id
WHERE t.amount_krw<>p.amount_krw AND t.analysis_snapshot->>'$.mock_scenario'='AMOUNT_MISMATCH';

SELECT 'unlabelled_amount_mismatch',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_trade t JOIN pg_db.pg_transaction p ON p.pg_id=t.pg_id AND p.payment_id=t.pg_payment_id
WHERE t.amount_krw<>p.amount_krw AND COALESCE(t.analysis_snapshot->>'$.mock_scenario','')<>'AMOUNT_MISMATCH';

SELECT 'source_state_consistency',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_trade t LEFT JOIN pg_db.pg_transaction p ON p.pg_id=t.pg_id AND p.payment_id=t.pg_payment_id
WHERE (t.status='CREATED' AND (t.pg_payment_id IS NOT NULL OR p.transaction_id IS NOT NULL))
 OR (t.status='COMPLETED' AND (t.service_completed_at IS NULL OR t.completion_event IS NULL OR t.service_completed_at<p.approved_at))
 OR (t.status<>'COMPLETED' AND (t.service_completed_at IS NOT NULL OR t.completion_event IS NOT NULL))
 OR (t.status='CANCELED' AND (t.cancel_status<>'CONFIRMED' OR p.status<>'CANCELED' OR p.canceled_at IS NULL))
 OR (t.cancel_status='REQUESTED' AND (p.customer_refund_status<>'PENDING' OR p.status<>'APPROVED'));

-- 실제 입금/지급 결과를 선입력하지 않는다. 정책 자격과 재원 확인은 별도 단계다.
SELECT 'no_fabricated_financial_results',
 (SELECT COUNT(*) FROM bank_core_db.core_deposit)+(SELECT COUNT(*) FROM bank_core_db.core_transfer),
 IF((SELECT COUNT(*) FROM bank_core_db.core_deposit)+(SELECT COUNT(*) FROM bank_core_db.core_transfer)=0,'PASS','FAIL');

-- 정산 시작 판단이 가능한 사례들의 분포. 최종 지급 가능 판정은 실제 입금 대사 후 수행한다.
WITH cases AS (
 SELECT CASE
 WHEN t.status='CREATED' THEN 'WAITING_PAYMENT'
 WHEN t.status='CANCELED' THEN 'EXCLUDED_CANCELED'
 WHEN t.cancel_status='REQUESTED' OR t.hold_status='HELD' THEN 'HELD'
 WHEN t.amount_krw<>g.amount_krw THEN 'TRADE_MISMATCH'
 WHEN c.contract_id IS NULL THEN 'NO_APPROVED_CONTRACT'
 WHEN m.status<>'ACTIVE' THEN 'MERCHANT_INACTIVE'
 WHEN c.confirm_rule->>'$.trigger_source'='PLATFORM' AND t.service_completed_at IS NULL THEN 'WAITING_USAGE'
 ELSE 'ELIGIBLE_BEFORE_FUND_CHECK' END outcome
 FROM platform_db.platform_trade t JOIN platform_db.platform_company p ON p.platform_key=t.platform_key
 JOIN platform_db.platform_seller s ON s.seller_id=t.seller_id
 JOIN bank_settlement_db.platform b ON b.platform_code=p.platform_code COLLATE utf8mb4_0900_bin
 JOIN bank_settlement_db.merchant m ON m.platform_id=b.platform_id AND m.merchant_code=s.merchant_code COLLATE utf8mb4_0900_bin
 LEFT JOIN bank_settlement_db.platform_merchant_contract c ON c.merchant_id=m.merchant_id AND c.platform_id=b.platform_id AND c.status='APPROVED'
 LEFT JOIN pg_db.pg_transaction g ON g.pg_id=t.pg_id AND g.payment_id=t.pg_payment_id
)
SELECT CONCAT('scenario_',outcome),COUNT(*),'PASS' FROM cases GROUP BY outcome;

SELECT 'pg_source_count',COUNT(*),IF(COUNT(*)=10000,'PASS','FAIL') FROM pg_db.pg_transaction;
SELECT 'platform_source_count',COUNT(*),IF(COUNT(*)=10000,'PASS','FAIL') FROM platform_db.platform_trade;
SELECT 'pg_date_range',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM pg_db.pg_transaction
WHERE approved_at < '2024-01-01' OR approved_at >= '2027-01-01';
SELECT 'platform_date_range',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM platform_db.platform_trade
WHERE created_at < '2024-01-01' OR created_at >= '2027-01-01'
 OR service_completed_at < created_at OR service_completed_at >= '2027-01-01';
SELECT 'woori_largest_card_issuer',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM
 (SELECT source_attributes->>'$.card_issuer' issuer,COUNT(*) cnt FROM pg_db.pg_transaction GROUP BY issuer) c
WHERE issuer<>'WOORI' AND cnt >= (SELECT COUNT(*) FROM pg_db.pg_transaction WHERE source_attributes->>'$.card_issuer'='WOORI');

-- 기존 1,000건의 취소는 과거 최종 상태로 정리되어 모두 환불 완료여야 한다.
SELECT 'additional_canceled_payments',COUNT(*),IF(COUNT(*)=1000,'PASS','FAIL')
FROM pg_db.pg_transaction WHERE transaction_id BETWEEN 30000 AND 30999 AND status='CANCELED';
SELECT 'additional_canceled_trades',COUNT(*),IF(COUNT(*)=1000,'PASS','FAIL')
FROM platform_db.platform_trade WHERE trade_id BETWEEN 30000 AND 30999 AND status='CANCELED' AND cancel_status='CONFIRMED';
SELECT 'additional_refund_distribution',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM (
 SELECT customer_refund_status, COUNT(*) cnt FROM pg_db.pg_transaction
 WHERE transaction_id BETWEEN 30000 AND 30999 GROUP BY customer_refund_status
 HAVING COUNT(*) <> CASE customer_refund_status WHEN 'SUCCEEDED' THEN 1000 ELSE -1 END
) invalid_distribution;

-- 항공·의약 플랫폼 확장 및 추가 거래 검증.
SELECT 'expanded_air_phm_platform_counts',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM (
 SELECT industry_code,COUNT(*) cnt FROM platform_db.platform_company
 WHERE industry_code IN ('AIR','PHM') GROUP BY industry_code HAVING COUNT(*)<>5
) invalid_counts;
SELECT 'additional_air_phm_trade_counts',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM (
 SELECT c.industry_code,COUNT(*) cnt FROM platform_db.platform_trade t
 JOIN platform_db.platform_company c USING(platform_key)
 WHERE t.trade_id BETWEEN 40000 AND 43999 GROUP BY c.industry_code HAVING COUNT(*)<>2000
) invalid_counts;
SELECT 'additional_air_phm_total',COUNT(*),IF(COUNT(*)=4000,'PASS','FAIL')
FROM platform_db.platform_trade WHERE trade_id BETWEEN 40000 AND 43999;
SELECT 'additional_air_phm_amount_variety',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM (
 SELECT c.industry_code FROM platform_db.platform_trade t
 JOIN platform_db.platform_company c USING(platform_key)
 WHERE t.trade_id BETWEEN 40000 AND 43999 GROUP BY c.industry_code
 HAVING COUNT(DISTINCT t.amount_krw)<1900 OR MIN(t.amount_krw)<=0
) insufficient_variety;

-- 1. 한국시간 결제 요일·시간 다양성: 기존 8,000건 모두에 적용한다.
SELECT 'payment_weekday_and_hour_variety',COUNT(DISTINCT DAYOFWEEK(approved_at + INTERVAL 9 HOUR)),
 IF(COUNT(DISTINCT DAYOFWEEK(approved_at + INTERVAL 9 HOUR))=7
 AND COUNT(DISTINCT HOUR(approved_at + INTERVAL 9 HOUR))=24,'PASS','FAIL')
FROM pg_db.pg_transaction WHERE transaction_id<50000;

-- 2. 항공 거래의 명절 전후·연휴·여름휴가 집중도(합성 모델).
SELECT 'air_holiday_and_summer_share_percent',ROUND(100*AVG(DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-02-05' AND '2024-02-12' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-09-11' AND '2024-09-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-01-23' AND '2025-01-30' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-09-30' AND '2025-10-09' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-02-11' AND '2026-02-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-09-20' AND '2026-09-27' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-05-02' AND '2024-05-06' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-10-02' AND '2024-10-06' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-05-01' AND '2025-05-06' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-06-05' AND '2025-06-08' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-08-13' AND '2025-08-17' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-02-26' AND '2026-03-02' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-05-21' AND '2026-05-25' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-08-13' AND '2026-08-17' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-10-01' AND '2026-10-05' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-10-07' AND '2026-10-11' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-12-23' AND '2026-12-27' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-07-20' AND '2024-08-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-07-20' AND '2025-08-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-07-20' AND '2026-08-18'),2),
 IF(AVG(DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-02-05' AND '2024-02-12' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-09-11' AND '2024-09-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-01-23' AND '2025-01-30' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-09-30' AND '2025-10-09' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-02-11' AND '2026-02-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-09-20' AND '2026-09-27' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-05-02' AND '2024-05-06' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-10-02' AND '2024-10-06' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-05-01' AND '2025-05-06' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-06-05' AND '2025-06-08' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-08-13' AND '2025-08-17' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-02-26' AND '2026-03-02' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-05-21' AND '2026-05-25' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-08-13' AND '2026-08-17' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-10-01' AND '2026-10-05' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-10-07' AND '2026-10-11' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-12-23' AND '2026-12-27' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2024-07-20' AND '2024-08-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2025-07-20' AND '2025-08-18' OR DATE(t.approved_at + INTERVAL 9 HOUR) BETWEEN '2026-07-20' AND '2026-08-18')>=0.75,'PASS','FAIL')
FROM pg_db.pg_transaction t JOIN pg_db.pg_merchant m USING(merchant_key)
WHERE m.platform_code LIKE 'PLT-AIR-%' AND t.transaction_id<50000;

-- 3. 2026-12-01 00:00:00 ~ 12-09 00:00:00 KST, 기존 1,000 + 추가 1,000건.
SELECT 'december_payment_count_kst',COUNT(*),IF(COUNT(*)=2000,'PASS','FAIL')
FROM pg_db.pg_transaction WHERE approved_at>='2026-11-30 15:00:00' AND approved_at<'2026-12-08 15:00:00';
SELECT 'december_trade_count_kst',COUNT(*),IF(COUNT(*)=2000,'PASS','FAIL')
FROM platform_db.platform_trade WHERE created_at>='2026-11-30 15:00:00' AND created_at<'2026-12-08 15:00:00';
SELECT 'december_daily_count_and_hours',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM (
 SELECT DATE(approved_at + INTERVAL 9 HOUR) local_day,COUNT(*) cnt FROM pg_db.pg_transaction
 WHERE approved_at>='2026-11-30 15:00:00' AND approved_at<'2026-12-08 15:00:00'
 GROUP BY local_day HAVING COUNT(*) <> CASE DAY(local_day) WHEN 1 THEN 205 WHEN 2 THEN 285 WHEN 3 THEN 195 WHEN 4 THEN 305 WHEN 5 THEN 235 WHEN 6 THEN 295 WHEN 7 THEN 215 WHEN 8 THEN 265 END
 OR COUNT(DISTINCT HOUR(approved_at + INTERVAL 9 HOUR))<>24
) invalid_days;
SELECT 'december_new_rows',COUNT(*),IF(COUNT(*)=1000,'PASS','FAIL')
FROM pg_db.pg_transaction WHERE transaction_id BETWEEN 50000 AND 50999;
SELECT 'pg_cancel_time_order',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM pg_db.pg_transaction
WHERE cancel_requested_at<approved_at OR canceled_at<approved_at OR canceled_at<cancel_requested_at;
SELECT 'platform_cancel_time_order',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM platform_db.platform_trade
WHERE cancel_requested_at<created_at;

-- 4. 최근 기간은 보존하고 과거 결제·주문만 최종 상태로 정리한다.
SELECT 'legacy_pg_batch_and_final_refund_state',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM pg_db.pg_transaction
WHERE (approved_at<'2026-11-30 15:00:00' OR approved_at>='2026-12-31 15:00:00')
 AND (batch_id IS NULL OR batch_id NOT LIKE 'LEGACY-%'
      OR (status='CANCELED' AND (customer_refund_status<>'SUCCEEDED' OR canceled_at IS NULL))
      OR (status='APPROVED' AND (customer_refund_status<>'NONE' OR cancel_id IS NOT NULL OR platform_cancel_request_id IS NOT NULL)));
SELECT 'legacy_platform_final_state',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_trade
WHERE (created_at<'2026-11-30 15:00:00' OR created_at>='2026-12-08 15:00:00')
 AND (status NOT IN ('COMPLETED','CANCELED') OR hold_status<>'CLEAR'
      OR (status='CANCELED' AND cancel_status<>'CONFIRMED')
      OR (status='COMPLETED' AND cancel_status<>'NONE'));
SELECT 'legacy_has_no_refund_request_to_collect',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_trade
WHERE (created_at<'2026-11-30 15:00:00' OR created_at>='2026-12-08 15:00:00') AND cancel_status='REQUESTED';
-- 담당자: 김다윤 / 날짜: 2026-12-04
-- 기능: 12월 합성 명세·송금과 재원 이력을 검증하고 정상 승인 중 명세 미수신 10건을 확인합니다.
SELECT 'december_pg_statement_batches',COUNT(*),IF(COUNT(*)=209,'PASS','FAIL')
FROM pg_db.pg_outbox WHERE message_type='PG_DEPOSIT' AND message_id REGEXP '^LAB-DAILY-DEPOSIT-202612[0-9]{2}:';
SELECT 'december_pg_remittance_batches',COUNT(*),IF(COUNT(*)=209,'PASS','FAIL')
FROM pg_db.pg_outbox WHERE message_type='PG_REMITTANCE_COMPLETED' AND message_id REGEXP '^LAB-DAILY-REMIT-202612[0-9]{2}:';
SELECT 'december_pg_statement_payments',SUM(JSON_LENGTH(payload->'$.items')),
 IF(SUM(JSON_LENGTH(payload->'$.items'))=1465,'PASS','FAIL')
FROM pg_db.pg_outbox WHERE message_type='PG_DEPOSIT';
SELECT 'only_december_pg_seed_messages',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM pg_db.pg_outbox WHERE message_type IN ('PG_DEPOSIT','PG_REMITTANCE_COMPLETED')
 AND message_id NOT REGEXP '^LAB-DAILY-(DEPOSIT|REMIT)-202612[0-9]{2}:';
SELECT 'pg_seed_payload_hashes',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM pg_db.pg_outbox WHERE payload_hash<>SHA2(CAST(payload AS CHAR CHARACTER SET utf8mb4),256);
SELECT 'december_pg_funding_transactions',COUNT(*),IF(COUNT(*)=1674,'PASS','FAIL') FROM pg_db.pg_fund_transaction;
SELECT 'pg_batch_funding_balanced',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM (
 SELECT batch_id FROM pg_db.pg_fund_transaction GROUP BY batch_id
 HAVING SUM(CASE WHEN transaction_type='PAYMENT_CAPTURED' THEN amount ELSE -amount END)<>0
) unbalanced_batches;
SELECT 'december_manifest_missing_scenario',COUNT(*),IF(COUNT(*)=10,'PASS','FAIL')
FROM pg_db.pg_transaction WHERE source_attributes->>'$.scenario'='PG_MANIFEST_MISSING_202612';
SELECT 'december_normal_payments_without_manifest',COUNT(*),IF(COUNT(*)=10,'PASS','FAIL')
FROM pg_db.pg_transaction t
WHERE t.approved_at>='2026-11-30 15:00:00' AND t.approved_at<'2026-12-31 15:00:00'
 AND t.status='APPROVED' AND t.cancel_requested_at IS NULL AND t.platform_cancel_request_id IS NULL
 AND NOT EXISTS (SELECT 1 FROM pg_db.pg_outbox o,
  JSON_TABLE(o.payload,'$.items[*]' COLUMNS(payment_id VARCHAR(100) PATH '$.payment_id')) j
  WHERE o.message_type='PG_DEPOSIT' AND o.payload->>'$.pg_id'=t.pg_id AND j.payment_id=t.payment_id);
SELECT 'no_fabricated_pg_funding_balance',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL') FROM pg_db.pg_funding_account WHERE balance<>0;
SELECT 'additional_december_pairs',COUNT(*),IF(COUNT(*)=1000,'PASS','FAIL')
FROM pg_db.pg_transaction p JOIN platform_db.platform_trade t
 ON t.pg_id=p.pg_id AND t.pg_payment_id=p.payment_id AND t.amount_krw=p.amount_krw
WHERE p.transaction_id BETWEEN 60000 AND 60999 AND t.trade_id BETWEEN 60000 AND 60999
 AND p.approved_at>='2026-11-30 15:00:00' AND p.approved_at<'2026-12-08 15:00:00'
 AND t.created_at>='2026-11-30 15:00:00' AND t.created_at<'2026-12-08 15:00:00';


-- 담당자: 김다윤 / 날짜: 2026-12-04
-- 기능: 추가 항공·의약 플랫폼의 계좌·승인 정책·계약 연결을 검증합니다.
SELECT 'added_platforms_active',COUNT(*),IF(COUNT(*)=6,'PASS','FAIL')
FROM bank_settlement_db.platform WHERE platform_id BETWEEN 1013 AND 1018 AND status='ACTIVE';
SELECT 'added_merchants_active',COUNT(*),IF(COUNT(*)=18,'PASS','FAIL')
FROM bank_settlement_db.merchant WHERE platform_id BETWEEN 1013 AND 1018 AND status='ACTIVE';
SELECT 'added_fund_account_links',COUNT(*),IF(COUNT(*)=6,'PASS','FAIL')
FROM bank_interface_db.interface_platform i
JOIN bank_core_db.core_account a ON a.account_id=i.fund_account_id
WHERE i.platform_id BETWEEN 1013 AND 1018 AND i.status='ACTIVE' AND a.status='ACTIVE'
 AND a.owner_type='FUND' AND a.owner_ref=CAST(i.platform_id AS CHAR)
 AND OCTET_LENGTH(a.account_number)>28 AND OCTET_LENGTH(a.account_number_hmac)=32;
SELECT 'added_recipient_account_links',COUNT(*),IF(COUNT(*)=24,'PASS','FAIL')
FROM (
 SELECT platform_id AS owner_id,'PLATFORM' AS owner_type,settlement_account_id AS account_id
 FROM bank_settlement_db.platform WHERE platform_id BETWEEN 1013 AND 1018
 UNION ALL SELECT merchant_id,'MERCHANT',settlement_account_id FROM bank_settlement_db.merchant
 WHERE platform_id BETWEEN 1013 AND 1018
) r JOIN bank_settlement_db.settlement_account s ON s.account_id=r.account_id
JOIN bank_core_db.core_account a ON a.account_id=s.core_account_id
WHERE s.owner_type=r.owner_type AND a.owner_type=r.owner_type AND a.owner_ref=CAST(r.owner_id AS CHAR)
 AND s.is_verified=1 AND s.status='ACTIVE' AND a.status='ACTIVE'
 AND ((r.owner_type='PLATFORM' AND s.platform_id=r.owner_id) OR (r.owner_type='MERCHANT' AND s.merchant_id=r.owner_id));
SELECT 'added_approved_platform_policies',COUNT(*),IF(COUNT(*)=6,'PASS','FAIL')
FROM bank_settlement_db.platform_template t JOIN bank_settlement_db.platform p ON p.platform_id=t.platform_id
JOIN bank_settlement_db.industry_template i ON i.template_id=t.industry_template_id
WHERE t.platform_id BETWEEN 1013 AND 1018 AND t.status='APPROVED' AND i.status='APPROVED'
 AND i.industry_id=p.industry_id AND t.final_fields->>'$.recipients.platform_id'=CAST(p.platform_id AS CHAR)
 AND t.final_fields->'$.confirm_rule'=i.confirm_rule AND t.final_fields->'$.settlement_cycle'=i.settlement_cycle;
SELECT 'added_one_approved_contract_each',COUNT(*),IF(COUNT(*)=18,'PASS','FAIL')
FROM (
 SELECT m.merchant_id FROM bank_settlement_db.merchant m
 JOIN bank_settlement_db.platform_merchant_contract c ON c.platform_id=m.platform_id AND c.merchant_id=m.merchant_id
 JOIN bank_settlement_db.platform_template t ON t.platform_template_id=c.platform_template_id AND t.platform_id=c.platform_id
 WHERE m.platform_id BETWEEN 1013 AND 1018 AND c.status='APPROVED' AND t.status='APPROVED'
  AND c.reviewed_by IS NOT NULL AND c.reviewed_at IS NOT NULL
  AND c.fee_bps=ROUND(CAST(t.final_fields->>'$.fee_policy.rate' AS DECIMAL(8,2))*100)
  AND c.confirm_rule=t.final_fields->'$.confirm_rule' AND c.settlement_cycle=t.final_fields->'$.settlement_cycle'
  AND c.recipients->>'$.merchant_ids[0]'=CAST(m.merchant_id AS CHAR)
 GROUP BY m.merchant_id HAVING COUNT(*)=1
) valid_contracts;
