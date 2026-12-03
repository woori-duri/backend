-- 7-2 입점사별 계약 목데이터. 필수 템플릿 FK 때문에 05 템플릿 이후 실행한다.
-- AIR/PHM 12개 입점사만 정책을 가진다. 나머지 업종은 등록 목록만 제공한다.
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
