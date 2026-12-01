-- 담당자: 최종관
-- 날짜: 2026-11-29
-- 기능: 지급 요청 키를 기록해 같은 지급 요청의 반복 반영을 방지합니다.
-- 같은 인증 주체가 같은 키를 다른 지급 지시에 재사용하는지 확인한다.
-- 잠금 순서의 첫 단계에서 쓰는 행이므로 아직 잠그지 않은 지급 지시에 외래키를 걸지 않는다.
-- 새 키는 이체가 확정된 트랜잭션에서만 함께 커밋된다.
CREATE TABLE IF NOT EXISTS bank_core_db.core_transfer_request (
    actor_hash CHAR(64) NOT NULL,
    key_hash CHAR(64) NOT NULL,
    payout_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (actor_hash, key_hash)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
