/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 이벤트 기록에서 판매자 정산 항목과 그 항목의 판매자 지급 지시에 남은 이벤트를 시간순으로 읽습니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementItemHistoryRepository {
    public record Row(String type, String evidence, LocalDateTime at) {}

    private final JdbcTemplate bank;

    public SettlementItemHistoryRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public List<Row> events(long itemId) {
        return bank.query("""
            SELECT e.event_type, e.evidence, e.occurred_at FROM bank_settlement_db.settlement_event e
            WHERE (e.entity_type = 'ITEM' AND e.entity_id = ?)
               OR (e.entity_type = 'PAYOUT' AND e.entity_id IN (
                    SELECT pi.payout_id FROM bank_settlement_db.settlement_payout_instruction pi
                    WHERE pi.seller_settlement_item_id = ? AND pi.recipient_type = 'MERCHANT'))
            ORDER BY e.occurred_at, e.event_id
            """, (rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDateTime.class)), itemId, itemId);
    }
}
