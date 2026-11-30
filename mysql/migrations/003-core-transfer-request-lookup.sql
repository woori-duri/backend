-- 담당자: 최종관
-- 날짜: 2026-11-29
-- 기능: 지급 지시와 요청자를 기준으로 지급 요청을 찾는 인덱스를 추가합니다.
-- 지급 지시 조회에서 동일 인증 주체의 요청 기록을 빠르게 찾는 인덱스다.
-- 새 DB에 이미 이 인덱스가 있으면 다시 만들지 않는다.
SET @core_transfer_lookup_sql = IF(
    EXISTS (SELECT 1 FROM information_schema.statistics
            WHERE table_schema = 'bank_core_db' AND table_name = 'core_transfer_request'
                AND index_name = 'idx_core_transfer_request_actor_payout'),
    'DO 0',
    'ALTER TABLE bank_core_db.core_transfer_request ADD INDEX idx_core_transfer_request_actor_payout (actor_hash, payout_id)'
);
PREPARE core_transfer_lookup_stmt FROM @core_transfer_lookup_sql;
EXECUTE core_transfer_lookup_stmt;
DEALLOCATE PREPARE core_transfer_lookup_stmt;
SET @core_transfer_lookup_sql = NULL;
