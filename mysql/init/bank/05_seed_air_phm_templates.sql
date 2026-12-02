-- 항공·의약품 업종 템플릿 4건과 플랫폼 템플릿 4건.
-- 01_schema, 02_seed, law.sql 적재 후 bank DB에서 실행한다.
-- 같은 버전이 있으면 정책 JSON만 갱신한다. 계약값은 검토용 기본값이다.
USE `bank_settlement_db`;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_bin;
SET time_zone = '+00:00';
START TRANSACTION;

-- 1. 업종 템플릿: 항공 결제승인형·탑승완료형, 의약품 결제승인형·납품검수형.
-- 법령이 정하지 않은 수수료율·정산 주기는 계약 기본값으로 표시한다.
-- law_refs는 적재된 law 테이블에서 실제 ID와 판본을 조회한다.
INSERT INTO `industry_template` (
  `industry_id`, `version`, `status`, `approved_by`, `approved_at`, `rejection_reason`,
  `recipients`, `fee_policy`, `confirm_rule`, `settlement_cycle`,
  `refund_policy`, `custom_fields`, `law_refs`
)
SELECT i.industry_id, s.version, 'APPROVED', 1, CURRENT_TIMESTAMP(3), NULL,
  -- 수취 대상: 플랫폼과 각 플랫폼에 소속된 입점사.
  JSON_OBJECT(
    'options', JSON_ARRAY('PLATFORM', 'MERCHANT'),
    'selected', JSON_ARRAY('PLATFORM', 'MERCHANT'),
    'option_details', JSON_ARRAY(
      JSON_OBJECT('code', 'PLATFORM', 'label', '플랫폼', 'execution_owner_type', 'PLATFORM'),
      JSON_OBJECT('code', 'MERCHANT', 'label', s.merchant_label, 'execution_owner_type', 'MERCHANT')
    ),
    'basis', JSON_OBJECT(
      'origin', 'AI_RECOMMENDATION',
      'reason', '플랫폼 수수료와 판매자 판매대금 지급 계약 초안',
      'law_ids', JSON_ARRAY(),
      'needs_review', TRUE
    )
  ),

  -- 수수료: 법정 요율이 아닌 계약 검토값.
  JSON_OBJECT(
    'rate', s.rate,
    'min', s.min_rate,
    'max', s.max_rate,
    'basis', JSON_OBJECT(
      'origin', 'AI_RECOMMENDATION',
      'reason', '계약 협상용 예시 수수료율',
      'law_ids', JSON_ARRAY(),
      'needs_review', TRUE
    )
  ),

  -- 거래 확정: PG 결제 승인 또는 플랫폼 거래 완료 이벤트.
  JSON_OBJECT(
    'source', s.confirm_source,
    'event', s.confirm_event,
    'delay_days', NULL,
    'basis', JSON_OBJECT(
      'origin', 'AI_RECOMMENDATION',
      'reason', s.confirm_reason,
      'law_ids', JSON_ARRAY(),
      'needs_review', TRUE
    )
  ),

  -- 지급 주기: 업종별 계약 검토값.
  JSON_OBJECT(
    'frequency', s.frequency,
    'settlement_event', s.settlement_event,
    'payout_days', s.payout_days,
    'day_type', s.day_type,
    'payout_weekday', NULL,
    'payout_week_offset', NULL,
    'payout_day_of_month', s.day_of_month,
    'basis', JSON_OBJECT(
      'origin', 'AI_RECOMMENDATION',
      'reason', s.cycle_reason,
      'law_ids', JSON_ARRAY(),
      'needs_review', TRUE
    )
  ),

  -- 환불: 항공 국내·국제여객의 실제 분쟁해결기준을 조건별로 연결한다.
  JSON_OBJECT(
    'refund_deadline_days', 3,
    'day_type', 'BUSINESS_DAY',
    'groups', CASE WHEN i.industry_code = 'AIR' THEN (
      SELECT COALESCE(JSON_ARRAYAGG(
        JSON_OBJECT(
          'group_key', CASE WHEN l.provision = '별표 2 항공 국내여객' THEN 'domestic' ELSE 'international' END,
          'group_name', CASE WHEN l.provision = '별표 2 항공 국내여객' THEN '국내 여객' ELSE '국제 여객' END,
          'conditions', JSON_ARRAY(
            JSON_OBJECT(
              'rule_id', CONCAT('air_unused_full_', l.law_id),
              'condition', '여객 사정으로 유효기간 내 전부 미사용 항공권 환급 요청',
              'cancel_timing', '유효기간 만료 전 · 전부 미사용',
              'deduction_rate', NULL,
              'responsible_party', 'CONSUMER',
              'legal_standard', '구입금액에서 계약상 취소수수료를 공제한 차액 환급',
              'basis', JSON_OBJECT('origin', 'DISPUTE_STANDARD', 'reason', '미사용 항공권 환급 기준', 'law_ids', JSON_ARRAY(l.law_id), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('취소수수료 액수와 약관상 기한 확인 필요')
            ),
            JSON_OBJECT(
              'rule_id', CONCAT('air_unused_partial_', l.law_id),
              'condition', '여객 사정으로 일부 사용한 항공권 환급 요청',
              'cancel_timing', '유효기간 만료 전 · 일부 사용',
              'deduction_rate', NULL,
              'responsible_party', 'CONSUMER',
              'legal_standard', '구입금액에서 사용구간 적용운임과 취소수수료를 공제한 차액 환급',
              'basis', JSON_OBJECT('origin', 'DISPUTE_STANDARD', 'reason', '일부 사용 항공권 환급 기준', 'law_ids', JSON_ARRAY(l.law_id), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('사용구간 운임과 취소수수료 확인 필요')
            ),
            JSON_OBJECT(
              'rule_id', CONCAT('air_infection_', l.law_id),
              'condition', '감염병 관련 운항 중단 등으로 계약 이행 불가',
              'cancel_timing', '계약 이행 불가 시',
              'deduction_rate', NULL,
              'responsible_party', 'OTHER',
              'legal_standard', '계약 해제 시 취소수수료 없이 항공운임 전액 환급',
              'basis', JSON_OBJECT('origin', 'DISPUTE_STANDARD', 'reason', '감염병 운항 중단 해결 기준', 'law_ids', JSON_ARRAY(l.law_id), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('해당 감염병 및 운항 중단 요건 확인 필요')
            ),
            JSON_OBJECT(
              'rule_id', CONCAT('air_infection_reduced_fee_', l.law_id),
              'condition', CASE WHEN l.provision = '별표 2 항공 국내여객'
                THEN '1급감염병 관련 재난사태 또는 심각 경보로 계약 이행이 상당히 어려운 경우'
                ELSE '특별여행주의보 또는 세계보건기구 감염병 경보로 계약 이행이 상당히 어려운 경우' END,
              'cancel_timing', '감염병 관련 계약 이행 곤란 시',
              'deduction_rate', NULL,
              'responsible_party', 'OTHER',
              'legal_standard', '계약 해제 시 취소수수료의 50%를 감경하고 나머지 수수료를 공제한 항공운임 환급',
              'basis', JSON_OBJECT('origin', 'DISPUTE_STANDARD', 'reason', '감염병 관련 취소수수료 감경 기준', 'law_ids', JSON_ARRAY(l.law_id), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('국내·국제별 감염병 경보와 적용 요건 확인 필요', '50%는 항공운임이 아니라 계약상 취소수수료의 감경률')
            )
          )
        )
      ), JSON_ARRAY())
      FROM `law` l
      WHERE l.category = 'AIR' AND l.law_name = '소비자분쟁해결기준'
        AND l.provision IN ('별표 2 항공 국내여객', '별표 2 항공 국제여객')
    ) ELSE (
      -- 의약품 B2B 계약에는 일률 적용하지 않는다. 소비자 통신판매인 경우에만 검토할 공통 법령이다.
      SELECT JSON_ARRAY(JSON_OBJECT(
        'group_key', 'consumer_online_sale',
        'group_name', '소비자 통신판매 해당 시',
        'conditions', JSON_ARRAY(
          JSON_OBJECT(
            'rule_id', CONCAT('phm_withdrawal_', l.law_id),
            'condition', '소비자 통신판매 계약에서 청약철회 요건을 충족한 경우',
            'cancel_timing', '계약서 수령 또는 공급일부터 7일 이내',
            'deduction_rate', NULL,
            'responsible_party', 'CONSUMER',
            'legal_standard', '청약철회 가능 여부와 사용·훼손 등 예외를 확인한 뒤 반환 및 환급',
            'basis', JSON_OBJECT('origin', 'LAW_REQUIREMENT', 'reason', '전자상거래법 청약철회 기간과 예외', 'law_ids', JSON_ARRAY(l.law_id), 'needs_review', TRUE),
            'exceptions', JSON_ARRAY('병원·약국 간 B2B 거래에는 자동 적용하지 않음', '사용·훼손 등 법정 제한 확인')
          ),
          JSON_OBJECT(
            'rule_id', CONCAT('phm_mismatch_', l.law_id),
            'condition', '표시·광고 또는 계약 내용과 다르게 공급된 경우',
            'cancel_timing', '공급일부터 3개월 이내 및 안 날부터 30일 이내',
            'deduction_rate', NULL,
            'responsible_party', 'BUSINESS',
            'legal_standard', '적용 대상 소비자 거래라면 청약철회 및 환급 여부 확인',
            'basis', JSON_OBJECT('origin', 'LAW_REQUIREMENT', 'reason', '전자상거래법 계약 불일치 청약철회', 'law_ids', JSON_ARRAY(l.law_id), 'needs_review', TRUE),
            'exceptions', JSON_ARRAY('소비자 통신판매 해당 여부 확인')
          )
        )
      ), JSON_OBJECT(
          'group_key', 'consumer_medicine_quality',
          'group_name', '의약품 소비자 품질 기준 · 적용 검토',
          'conditions', JSON_ARRAY(
            JSON_OBJECT(
              'rule_id', 'phm_contaminated_reference',
              'condition', '이물혼입 또는 변질·부패가 확인된 의약품',
              'cancel_timing', '품질 하자 확인 시',
              'deduction_rate', NULL,
              'responsible_party', 'BUSINESS',
              'legal_standard', '제품교환 또는 구입가 환급',
              'basis', JSON_OBJECT('origin', 'UNVERIFIED', 'reason', '국가법령정보센터 의약품·의약외품 소비자분쟁해결기준 참고. law 테이블 미적재: https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=34', 'law_ids', JSON_ARRAY(), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('소비자 거래의 품질 분쟁에 한해 검토', '현재 law 테이블 근거 ID 없음')
            ),
            JSON_OBJECT(
              'rule_id', 'phm_expired_reference',
              'condition', '유효기간 경과 또는 품질·성능·기능 불량',
              'cancel_timing', '기한 경과·불량 확인 시',
              'deduction_rate', NULL,
              'responsible_party', 'BUSINESS',
              'legal_standard', '제품교환 또는 구입가 환급',
              'basis', JSON_OBJECT('origin', 'UNVERIFIED', 'reason', '국가법령정보센터 의약품·의약외품 소비자분쟁해결기준 참고. law 테이블 미적재: https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=34', 'law_ids', JSON_ARRAY(), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('구매·공급 시점과 품질 하자 확인 필요')
            ),
            JSON_OBJECT(
              'rule_id', 'phm_shortage_reference',
              'condition', '공급 수량 부족',
              'cancel_timing', '수량 부족 확인 시',
              'deduction_rate', NULL,
              'responsible_party', 'BUSINESS',
              'legal_standard', '부족수량 지급. 구입가 환급으로 단정하지 않음',
              'basis', JSON_OBJECT('origin', 'UNVERIFIED', 'reason', '국가법령정보센터 의약품·의약외품 소비자분쟁해결기준 참고. law 테이블 미적재: https://www.law.go.kr/LSW/flDownload.do?flSeq=159470209#page=34', 'law_ids', JSON_ARRAY(), 'needs_review', TRUE),
              'exceptions', JSON_ARRAY('환불 대신 부족수량 지급 기준')
            )
          )
      ), JSON_OBJECT(
        'group_key', 'b2b_return_example',
        'group_name', '약국 B2B 공개 사례 · 계약 확인',
        'conditions', JSON_ARRAY(
          JSON_OBJECT(
            'rule_id', 'phm_upharm_unopened',
            'condition', '유팜몰 공개 사례의 미개봉 의약품 반품 신청',
            'cancel_timing', '구매 후 6개월 이내 · 미개봉',
            'deduction_rate', NULL,
            'responsible_party', 'OTHER',
            'legal_standard', '해당 사업자 사례에서는 구매금액으로 환불·교환. 실제 계약과 제조사별 정책 확인 필요',
            'basis', JSON_OBJECT('origin', 'AI_RECOMMENDATION', 'reason', '유팜몰 공개 반품 안내 사례: https://www.upharmmall.co.kr/Mypage/myorder_return_apply.aspx', 'law_ids', JSON_ARRAY(), 'needs_review', TRUE),
            'exceptions', JSON_ARRAY('다른 플랫폼에 자동 적용하지 않음', '개봉·특가 품목 및 제조사별 제한 확인', '고객변심 반품 배송비는 해당 사례에서 약국 부담')
          )
        )
      ))
      FROM `law` l
      WHERE l.category = 'COMMON'
        AND l.law_name = '전자상거래 등에서의 소비자보호에 관한 법률'
        AND l.provision = '제17조(청약철회등)'
      ORDER BY l.effective_from DESC LIMIT 1
    ) END,
    'basis', JSON_OBJECT(
      'origin', 'AI_RECOMMENDATION',
      'reason', s.refund_reason,
      'law_ids', JSON_ARRAY(),
      'needs_review', TRUE
    )
  ),
  -- 업종별 추가 확인 항목.
  CASE i.industry_code
    WHEN 'AIR' THEN JSON_ARRAY(
      JSON_OBJECT(
        'key', 'flight_number',
        'name', '항공편 번호',
        'format', 'text',
        'required', TRUE,
        'value', NULL,
        'basis', JSON_OBJECT(
          'origin', 'AI_RECOMMENDATION',
          'reason', s.confirm_reason,
          'law_ids', JSON_ARRAY(),
          'needs_review', TRUE
        )
      )
    )
    ELSE JSON_ARRAY(
      JSON_OBJECT(
        'key', 'supplier_license',
        'name', '의약품 공급자 허가번호',
        'format', 'text',
        'required', TRUE,
        'value', NULL,
        'basis', JSON_OBJECT(
          'origin', 'LAW_REQUIREMENT',
          'reason', s.confirm_reason,
          'law_ids', (
            SELECT COALESCE(JSON_ARRAYAGG(l.law_id), JSON_ARRAY())
            FROM `law` l
            WHERE l.category = 'PHM'
              AND l.law_name = '약사법'
              AND l.provision IN ('제44조제1항', '제45조제1항')
          ),
          'needs_review', TRUE
        )
      )
    )
  END,

  -- 법령 참조: 실제 법령 ID, 조문, 판본, 적용 화면 항목.
  (
    SELECT COALESCE(
      JSON_ARRAYAGG(
        JSON_OBJECT(
          'law_id', l.law_id,
          'provision', l.provision,
          'version_label', l.version_label,
          'field_paths', CASE WHEN l.category = 'COMMON' OR i.industry_code = 'AIR'
                              THEN JSON_ARRAY('refund_policy.groups')
                              ELSE JSON_ARRAY('custom_fields') END
        )
      ),
      JSON_ARRAY()
    )
    FROM `law` l
    WHERE (l.category = 'AIR' AND i.industry_code = 'AIR'
           AND l.law_name = '소비자분쟁해결기준'
           AND l.provision IN ('별표 2 항공 국내여객', '별표 2 항공 국제여객'))
       OR (i.industry_code = 'PHM' AND (
           (l.category = 'PHM' AND l.law_name = '약사법'
            AND l.provision IN ('제44조제1항', '제45조제1항'))
           OR (l.category = 'COMMON'
               AND l.law_name = '전자상거래 등에서의 소비자보호에 관한 법률'
               AND l.provision = '제17조(청약철회등)')))
  )
FROM `industry` i
JOIN (
  -- 항공: 결제 승인 시 확정, 승인 후 3영업일 지급.
  SELECT 'AIR' code, 'AIR-PAYMENT-V1' version, '항공사' merchant_label,
         7.0 rate, 0.0 min_rate, 7.0 max_rate,
         'PG' confirm_source, 'PAYMENT_APPROVED' confirm_event,
         '결제 승인 시 확정' confirm_reason,
         'AFTER_EVENT' frequency, NULL settlement_event, 3 payout_days,
         'BUSINESS_DAY' day_type, NULL day_of_month,
         '결제 승인 후 3영업일 지급' cycle_reason,
         '운임과 취소 시점별 환급 조건 확인' refund_reason

  UNION ALL
  -- 항공: 탑승 완료 시 확정, 완료 후 3영업일 지급.
  SELECT 'AIR', 'AIR-FLIGHT-V1', '항공사', 5.0, 0.0, 7.0,
         'PLATFORM', 'FLIGHT_USED', '탑승 완료 시 확정',
         'AFTER_EVENT', 'FLIGHT_USED', 3, 'BUSINESS_DAY', NULL,
         '탑승 완료 후 3영업일 지급', '결항·미탑승 운임 조건 확인'

  UNION ALL
  -- 의약품: 결제 승인 시 확정, 월 단위 지급.
  SELECT 'PHM', 'PHM-PAYMENT-V1', '의약품 공급사', 8.0, 2.2, 11.0,
         'PG', 'PAYMENT_APPROVED', '결제 승인 시 확정',
         'MONTHLY', NULL, NULL, NULL, 10,
         '월 마감 후 10일 지급 조건 검토', '반품 품목과 회수·검수 조건 확인'

  UNION ALL
  -- 의약품: 납품 검수 완료 시 확정, 완료 후 5영업일 지급.
  SELECT 'PHM', 'PHM-ACCEPTED-V1', '의약품 공급사', 6.0, 2.2, 11.0,
         'PLATFORM', 'DELIVERY_ACCEPTED', '납품 검수 완료 시 확정',
         'AFTER_EVENT', 'DELIVERY_ACCEPTED', 5, 'BUSINESS_DAY', NULL,
         '납품 검수 후 5영업일 지급', '유통기한·보관 상태와 검수 결과 확인'
) s ON s.code = i.industry_code
WHERE i.is_active = 1
ON DUPLICATE KEY UPDATE
  status = 'APPROVED',
  approved_by = 1,
  approved_at = CURRENT_TIMESTAMP(3),
  rejection_reason = NULL,
  recipients = VALUES(recipients),
  fee_policy = VALUES(fee_policy),
  confirm_rule = VALUES(confirm_rule),
  settlement_cycle = VALUES(settlement_cycle),
  refund_policy = VALUES(refund_policy),
  custom_fields = VALUES(custom_fields),
  law_refs = VALUES(law_refs);

-- 2. 플랫폼 템플릿: 1001/1003은 업종 정책 그대로, 1002/1004는 수수료만 수정.
-- 1001/1004는 조건부 지급보류, 1002/1003은 지급보류를 사용하지 않는다.
-- merchant_ids는 ZIP의 merchant 행에서 해당 플랫폼 소속 ID를 조회한다.
INSERT INTO `platform_template` (
  `platform_id`, `industry_template_id`, `version`, `status`,
  `override_fields`, `final_fields`, `hold_policy`,
  `approved_by`, `approved_at`, `rejection_reason`, `created_at`
)
SELECT
  p.platform_id,
  t.template_id,
  CONCAT('PLT-', p.platform_id, '-V1'),
  'APPROVED',

  -- 수정 항목: 1001/1003은 비어 있고 1002/1004는 수수료만 변경.
  CASE WHEN p.platform_id IN (1001, 1003) THEN JSON_OBJECT()
       ELSE JSON_OBJECT(
         'fee_policy', JSON_SET(
           t.fee_policy,
           '$.rate', CASE p.platform_id WHEN 1002 THEN 4.5 ELSE 5.5 END
         )
       ) END,

  -- 최종 항목: 상속한 정책 전체와 실제 플랫폼·입점사 ID.
  JSON_OBJECT(
    'recipients', JSON_SET(
      t.recipients,
      '$.platform_id', p.platform_id,
      '$.merchant_ids', (
        SELECT COALESCE(JSON_ARRAYAGG(m.merchant_id), JSON_ARRAY())
        FROM `merchant` m
        WHERE m.platform_id = p.platform_id
      )
    ),
    'fee_policy', CASE WHEN p.platform_id IN (1001, 1003) THEN t.fee_policy
                       ELSE JSON_SET(
                         t.fee_policy,
                         '$.rate', CASE p.platform_id WHEN 1002 THEN 4.5 ELSE 5.5 END
                       ) END,
    'confirm_rule', t.confirm_rule,
    'settlement_cycle', t.settlement_cycle,
    'refund_policy', t.refund_policy,
    'custom_fields', t.custom_fields,
    'law_refs', t.law_refs
  ),

  -- 지급보류: 실제 사유와 해제 조건을 명시한 두 사례.
  CASE WHEN p.platform_id IN (1001, 1004) THEN JSON_OBJECT(
         'enabled', TRUE,
         'reasons', JSON_ARRAY(
           '결제 취소 또는 차지백 확인',
           '주문 금액 불일치 확인'
         ),
         'notice_required', TRUE,
         'release_condition', '원인 해소와 증빙 확인 후 해제',
         'needs_review', TRUE
       ) ELSE JSON_OBJECT(
         'enabled', FALSE,
         'reasons', JSON_ARRAY(),
         'notice_required', FALSE,
         'release_condition', NULL,
         'needs_review', TRUE
       ) END,

  1, CURRENT_TIMESTAMP(3), NULL, CURRENT_TIMESTAMP(3)
FROM `platform` p
JOIN `industry_template` t
  ON t.industry_id = p.industry_id
 AND t.version = CASE p.platform_id
                   WHEN 1001 THEN 'AIR-PAYMENT-V1'
                   WHEN 1002 THEN 'AIR-FLIGHT-V1'
                   WHEN 1003 THEN 'PHM-PAYMENT-V1'
                   WHEN 1004 THEN 'PHM-ACCEPTED-V1'
                 END
WHERE p.platform_id IN (1001, 1002, 1003, 1004)
  AND EXISTS (
    SELECT 1 FROM `merchant` m WHERE m.platform_id = p.platform_id
  )
ON DUPLICATE KEY UPDATE
  industry_template_id = VALUES(industry_template_id),
  status = 'APPROVED',
  approved_by = 1,
  approved_at = CURRENT_TIMESTAMP(3),
  rejection_reason = NULL,
  override_fields = VALUES(override_fields),
  final_fields = VALUES(final_fields),
  hold_policy = VALUES(hold_policy);
-- 시연 승인본은 플랫폼과 연결 입점사도 활성화한다.
UPDATE `platform` SET `status` = 'ACTIVE' WHERE `platform_id` IN (1001, 1002, 1003, 1004);
UPDATE `merchant` SET `status` = 'ACTIVE' WHERE `platform_id` IN (1001, 1002, 1003, 1004);
-- 계약 원문은 별도 심사 대상이므로 승인 상태로 위조하지 않고 템플릿만 연결한다.
UPDATE `platform_merchant_contract` c
JOIN `platform_template` t ON t.platform_id = c.platform_id AND t.version = CONCAT('PLT-', c.platform_id, '-V1')
SET c.platform_template_id = t.platform_template_id
WHERE c.platform_id IN (1001, 1002, 1003, 1004);
COMMIT;
