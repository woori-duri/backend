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
 SELECT 'AIR' code,'AIR-PAYMENT-V1' version,7.0 rate,'PG' trigger_source,
        'PAYMENT_APPROVED' event,0 days,3 payout_days,'BUSINESS_DAY' day_basis,'10:00:00' payout_time
 UNION ALL SELECT 'AIR','AIR-FLIGHT-V1',5.0,'PLATFORM','FLIGHT_COMPLETED',0,3,'CALENDAR_DAY','10:00:00'
 UNION ALL SELECT 'PHM','PHM-PAYMENT-V1',8.0,'PG','PAYMENT_APPROVED',0,2,'CALENDAR_DAY','14:00:00'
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
