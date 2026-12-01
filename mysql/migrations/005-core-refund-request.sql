-- 담당자: 최종관
-- 날짜: 2026-11-30
-- 기능: 반환 요청 키를 기록해 같은 반환 요청의 반복 반영을 방지합니다.
-- 반환 거래와 같은 트랜잭션에 요청 키의 원문 대신 해시를 저장한다.
CREATE TABLE IF NOT EXISTS bank_core_db.core_refund_request (
    actor_hash CHAR(64) NOT NULL,
    key_hash CHAR(64) NOT NULL,
    refund_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (actor_hash, key_hash),
    KEY idx_core_refund_request_actor_refund (actor_hash, refund_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- PG 반환 계좌를 잠글 때 동일 PG의 후보만 인덱스로 찾는다.
SET @core_pg_return_index_sql = IF(
    EXISTS (SELECT 1 FROM information_schema.statistics
            WHERE table_schema = 'bank_core_db' AND table_name = 'core_account'
                AND index_name = 'idx_core_account_owner_lookup'),
    'DO 0',
    'ALTER TABLE bank_core_db.core_account ADD INDEX idx_core_account_owner_lookup (owner_type, owner_ref, status, account_id)'
);
PREPARE core_pg_return_index_stmt FROM @core_pg_return_index_sql;
EXECUTE core_pg_return_index_stmt;
DEALLOCATE PREPARE core_pg_return_index_stmt;
SET @core_pg_return_index_sql = NULL;
