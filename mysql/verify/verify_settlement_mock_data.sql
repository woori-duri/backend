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
UNION ALL SELECT 'order_states',COUNT(DISTINCT status),IF(COUNT(DISTINCT status)=4,'PASS','FAIL')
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
WHERE g.merchant_key IS NULL OR a.account_id IS NULL OR a.owner_type<>'FUND' OR a.owner_ref<>CAST(p.platform_id AS CHAR);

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
 SELECT p.platform_id owner_id,'PLATFORM' owner_type,p.settlement_account_id account_id
 FROM bank_settlement_db.platform p
 UNION ALL SELECT m.merchant_id,'MERCHANT',m.settlement_account_id FROM bank_settlement_db.merchant m
) r LEFT JOIN bank_settlement_db.settlement_account s ON s.account_id=r.account_id
WHERE s.account_id IS NULL OR s.owner_type<>r.owner_type
 OR (r.owner_type='PLATFORM' AND s.platform_id<>r.owner_id)
 OR (r.owner_type='MERCHANT' AND s.merchant_id<>r.owner_id);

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

SELECT 'only_air_phm_source_rows',COUNT(*),IF(COUNT(*)=0,'PASS','FAIL')
FROM platform_db.platform_trade t JOIN platform_db.platform_company p USING(platform_key)
WHERE p.industry_code NOT IN ('AIR','PHM');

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
