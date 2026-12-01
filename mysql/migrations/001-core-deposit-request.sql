-- 담당자: 최종관
-- 날짜: 2026-11-26
-- 기능: 입금 요청 키를 기록해 같은 요청이 여러 번 반영되는 것을 방지합니다.
-- 기존 DB에 추가로 적용한다. 데이터 삭제·기존 테이블 변경은 하지 않는다.
-- 인증 주체와 요청 키의 SHA-256을 저장한다. 원문 토큰·인증 정보는 저장하지 않는다.
-- 같은 주체+키에 다른 입금 본문을 보내는 것을 재시작 후에도 차단한다.
CREATE TABLE IF NOT EXISTS bank_core_db.core_deposit_request (
    actor_hash CHAR(64) NOT NULL,
    key_hash CHAR(64) NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    deposit_id BIGINT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (actor_hash, key_hash),
    CONSTRAINT fk_core_deposit_request_deposit FOREIGN KEY (deposit_id)
        REFERENCES bank_core_db.core_deposit(deposit_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
