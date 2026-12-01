-- 담당자: 최종관 / 날짜: 2026-11-30
-- 기능: 자동 수집이 재시작 뒤 이어 읽을 원천 ID를 은행 대외계에 보관합니다.
CREATE TABLE IF NOT EXISTS bank_interface_db.interface_import_checkpoint (
    stream_type VARCHAR(32) NOT NULL,
    last_source_id BIGINT NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    PRIMARY KEY (stream_type),
    CHECK (stream_type IN ('PLATFORM_ORDER', 'PG_PAYMENT') AND last_source_id >= 0)
) ENGINE=InnoDB;
