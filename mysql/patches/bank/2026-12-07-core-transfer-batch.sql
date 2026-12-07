-- 담당자: 최종관
-- 날짜: 2026-12-07
-- 기능: 이미 만들어진 은행 DB(bank_core_db)에 같은 계좌 묶음 송금 기록 표 2개를 추가합니다. 여러 번 실행해도 안전합니다(이미 있으면 건너뜀).
-- 사용: 컨테이너를 새로 만들면 init.sql에 이미 들어 있어 필요 없습니다. 이미 만들어진 공용 DB·RDS에만 직접 실행합니다.
-- 실행 순서: core_transfer_batch → core_transfer_batch_item (뒤 표가 앞 표와 core_transfer를 참조)

CREATE TABLE IF NOT EXISTS bank_core_db.core_transfer_batch (
    batch_id BIGINT NOT NULL AUTO_INCREMENT,
    from_account_id BIGINT NOT NULL,
    to_account_id BIGINT NOT NULL,
    item_count INT UNSIGNED NOT NULL,
    amount DECIMAL(19,0) NOT NULL,
    requested_at DATETIME(3) NOT NULL,
    completed_at DATETIME(3) NOT NULL,
    PRIMARY KEY (batch_id),
    KEY idx_core_transfer_batch_01 (to_account_id, completed_at),
    CONSTRAINT chk_core_transfer_batch_01 CHECK (amount>0 AND item_count>0 AND from_account_id<>to_account_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS bank_core_db.core_transfer_batch_item (
    batch_id BIGINT NOT NULL,
    payout_id BIGINT NOT NULL,
    PRIMARY KEY (batch_id, payout_id),
    UNIQUE KEY uk_core_transfer_batch_item_01 (payout_id),
    CONSTRAINT fk_core_transfer_batch_item_batch FOREIGN KEY (batch_id)
        REFERENCES bank_core_db.core_transfer_batch(batch_id),
    CONSTRAINT fk_core_transfer_batch_item_transfer FOREIGN KEY (payout_id)
        REFERENCES bank_core_db.core_transfer(payout_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

-- 확인: 두 줄이 나오면 완료
SELECT table_name FROM information_schema.tables
 WHERE table_schema = 'bank_core_db' AND table_name IN ('core_transfer_batch', 'core_transfer_batch_item');
