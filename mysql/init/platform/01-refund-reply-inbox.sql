-- 담당자: 최종관
-- 날짜: 2026-11-30
-- 기능: 은행 환불 회신의 수신 내역을 은행 메시지 ID별로 저장합니다.
CREATE TABLE IF NOT EXISTS `platform_db`.bank_refund_reply_inbox (
    bank_message_id BIGINT NOT NULL,
    peer_id VARCHAR(64) NOT NULL,
    message_type VARCHAR(32) NOT NULL,
    external_id VARCHAR(100) NOT NULL,
    payload JSON NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    received_at DATETIME(3) NOT NULL,
    PRIMARY KEY (bank_message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
