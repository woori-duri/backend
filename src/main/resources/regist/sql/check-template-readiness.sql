-- 템플릿 생성 전 점검용 조회입니다. 데이터 추가/수정/삭제는 하지 않습니다.
-- 먼저 현재 연결 DB와 테이블 위치를 확인하세요.
SELECT DATABASE() AS connected_database;

SELECT table_schema, table_name
FROM information_schema.tables
WHERE table_name IN ('industry', 'law', 'industry_template')
  AND table_schema NOT IN ('mysql', 'sys', 'performance_schema', 'information_schema')
ORDER BY table_schema, table_name;

-- 세 테이블이 있는 DB를 선택한 뒤 아래 조회를 실행하세요.
-- 코드와 동일하게 한국 날짜 기준으로 시행/검증 여부를 확인합니다.
SET @today_kst = DATE(UTC_TIMESTAMP() + INTERVAL 9 HOUR);

SELECT i.industry_code, i.industry_name, i.is_active,
       COUNT(l.law_id) AS usable_industry_law_count
FROM industry i
LEFT JOIN law l ON l.category = i.industry_code
  AND UPPER(l.law_type) <> 'TEST'
  AND l.effective_from <= @today_kst
  AND l.verified_at <= @today_kst
  AND TRIM(l.source_text) <> ''
  AND TRIM(l.source_url) <> ''
GROUP BY i.industry_id, i.industry_code, i.industry_name, i.is_active
ORDER BY i.industry_code;

-- 입력 조건을 충족하는 후보 수입니다. 서비스의 최신 판본 선별 결과와는 다를 수 있습니다.
-- 이 조회는 법령 내용의 정확성이나 최신성을 검증하지 않습니다.
SELECT category, COUNT(*) AS candidate_law_count
FROM law
WHERE UPPER(law_type) <> 'TEST'
  AND effective_from <= @today_kst
  AND verified_at <= @today_kst
  AND TRIM(source_text) <> ''
  AND TRIM(source_url) <> ''
GROUP BY category
ORDER BY category;
