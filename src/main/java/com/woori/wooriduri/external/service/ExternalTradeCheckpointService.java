/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 플랫폼 주문과 PG 결제 자동 수집 위치를 각각 MySQL에 저장합니다.
 */
package com.woori.wooriduri.external.service;

import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ExternalTradeCheckpointService {
    public enum Stream {
        PLATFORM_ORDER, PG_PAYMENT
    }

    private final JdbcTemplate bank;

    public ExternalTradeCheckpointService(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 저장된 위치를 우선 사용하고 최초 실행에만 목데이터 끝을 시작 위치로 기록합니다.
     */
    public long loadOrInitialize(Stream stream, LongSupplier initialPosition) {
        var rows = bank.queryForList("""
            SELECT last_source_id FROM bank_interface_db.interface_import_checkpoint WHERE stream_type = ?
            """, Long.class, stream.name());
        if (!rows.isEmpty()) {
            return rows.getFirst();
        }

        // 최초 실행이 겹쳐도 먼저 저장된 위치를 다른 실행이 덮어쓰지 않는다.
        bank.update("""
            INSERT INTO bank_interface_db.interface_import_checkpoint (stream_type, last_source_id, updated_at)
            VALUES (?, ?, UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE stream_type = stream_type
            """, stream.name(), initialPosition.getAsLong());
        return bank.queryForObject("""
            SELECT last_source_id FROM bank_interface_db.interface_import_checkpoint WHERE stream_type = ?
            """, Long.class, stream.name());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 수집 결과가 DB에 반영된 뒤 체크포인트를 앞으로 이동합니다.
     */
    public void advance(Stream stream, long completedThrough) {
        // 수집 결과가 바뀌지 않은 주기나 느린 실행이 더 최신 위치를 덮어쓰지 않도록 한다.
        bank.update("""
            UPDATE bank_interface_db.interface_import_checkpoint
            SET last_source_id = ?, updated_at = UTC_TIMESTAMP(3)
            WHERE stream_type = ? AND last_source_id < ?
            """, completedThrough, stream.name(), completedThrough);
    }
}
