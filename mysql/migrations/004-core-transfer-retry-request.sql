-- 담당자: 최종관
-- 날짜: 2026-11-29
-- 기능: 지급 재시도 요청의 내용을 확인하는 해시 컬럼을 추가합니다.
-- 기존 지급 실행 요청은 NULL을 유지한다. 재시도에는 사유와 예상 상태를 포함한 해시를 저장한다.
-- 같은 SQL을 기존 DB에 다시 적용해도 컬럼을 중복 추가하지 않는다.
SET @core_retry_request_sql = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = 'bank_core_db' AND table_name = 'core_transfer_request'
                AND column_name = 'retry_payload_hash'),
    'DO 0',
    'ALTER TABLE bank_core_db.core_transfer_request ADD COLUMN retry_payload_hash CHAR(64) NULL'
);
PREPARE core_retry_request_stmt FROM @core_retry_request_sql;
EXECUTE core_retry_request_stmt;
DEALLOCATE PREPARE core_retry_request_stmt;
SET @core_retry_request_sql = NULL;
