/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 결제 승인 기준으로 먼저 승인된 미지급 정산 항목을 찾아, 이용 전 건은 이용 대기로 되돌리고 이용 완료 건은 이용 완료 기준 지급일로 다시 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementUsageRealignRepository {
    /** 승인됐지만 아직 지급 지시가 하나도 없는 항목(이미 돈이 나간 건은 절대 건드리지 않음). */
    private static final String APPROVED_UNPAID = """
        i.approval_status = 'APPROVED'
        AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                        WHERE pi.seller_settlement_item_id = i.seller_settlement_item_id)
        """;
    private static final String ORDER_JOIN = """
        JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = i.trade_reconciliation_id
        JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
        """;

    private final JdbcTemplate bank;

    public SettlementUsageRealignRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public record Reschedule(long id, LocalDateTime qualifiedAt, String cycle) {}

    /** 이용 전인데 승인된 항목 번호. */
    public List<Long> findUnusedApproved() {
        return bank.queryForList("SELECT i.seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items i "
            + ORDER_JOIN + " WHERE " + APPROVED_UNPAID
            + " AND (o.order_status <> 'COMPLETED' OR o.service_completed_at IS NULL)", Long.class);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 이용 전 승인 항목을 이용 대기 항목과 같은 모양(승인·계산·일정 없음)으로 되돌리고, 낡은 지급 점검 기록을 지웁니다.
     */
    public int revertToUsageWait(List<Long> ids, LocalDateTime now) {
        if (ids.isEmpty()) return 0;
        String in = SettlementBatch.placeholders(ids);
        Object[] args = ids.toArray();
        bank.update(("DELETE pc FROM bank_settlement_db.payout_checks pc "
            + "JOIN bank_settlement_db.seller_settlement_items i ON i.seller_settlement_item_id = pc.seller_settlement_item_id "
            + "WHERE pc.seller_settlement_item_id IN (%s) AND " + APPROVED_UNPAID).formatted(in), args);
        Object[] updateArgs = new Object[ids.size() + 1];
        updateArgs[0] = now;
        System.arraycopy(args, 0, updateArgs, 1, ids.size());
        return bank.update(("""
            UPDATE bank_settlement_db.seller_settlement_items i
            SET i.eligibility_status = 'WAITING_USAGE', i.eligibility_reason = 'SERVICE_NOT_COMPLETED',
                i.qualified_at = NULL, i.scheduled_payout_date = NULL, i.scheduled_at = NULL,
                i.calculation_status = 'BLOCKED', i.calculation_reason = 'SERVICE_NOT_COMPLETED',
                i.settlement_base_amount = NULL, i.platform_fee_amount = 0, i.seller_discount_burden_amount = NULL,
                i.seller_pg_fee_burden_amount = NULL, i.seller_settlement_amount = NULL, i.platform_payout_amount = NULL,
                i.approval_status = 'PENDING', i.approved_at = NULL, i.approval_mode = NULL, i.checked_at = ?,
                i.input_snapshot = JSON_SET(JSON_REMOVE(i.input_snapshot, '$.approval', '$.schedule', '$.calculation'),
                    '$.eligibility.status', 'WAITING_USAGE', '$.eligibility.reason', 'SERVICE_NOT_COMPLETED',
                    '$.eligibility.qualified_at', NULL,
                    '$.usage_realign', JSON_OBJECT('action', 'REVERTED_TO_USAGE_WAIT',
                        'reason', 'SETTLEMENT_REQUIRES_SERVICE_COMPLETION'))
            WHERE i.seller_settlement_item_id IN (%s) AND
            """ + APPROVED_UNPAID).formatted(in), updateArgs);
    }

    /** 이용은 끝났지만 자격 시각이 "이용 완료 + 계약 일수"와 다른 승인 항목(결제 승인 기준으로 계산된 건). */
    public List<Reschedule> findMisalignedCompleted() {
        return bank.query("""
            SELECT i.seller_settlement_item_id,
                   TIMESTAMPADD(DAY, CAST(JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule, '$.days')) AS UNSIGNED),
                                o.service_completed_at) AS usage_qualified_at,
                   c.settlement_cycle
            FROM bank_settlement_db.seller_settlement_items i
            """ + ORDER_JOIN + """
            JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id = i.contract_id
            WHERE""" + " " + APPROVED_UNPAID + """
              AND o.order_status = 'COMPLETED' AND o.service_completed_at IS NOT NULL
              AND JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule, '$.days')) REGEXP '^[0-9]+$'
              AND i.qualified_at <> TIMESTAMPADD(DAY,
                    CAST(JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule, '$.days')) AS UNSIGNED), o.service_completed_at)
            ORDER BY i.seller_settlement_item_id
            """, (rs, n) -> new Reschedule(rs.getLong(1),
                rs.getObject("usage_qualified_at", LocalDateTime.class), rs.getString("settlement_cycle")));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 이용 완료 기준 자격 시각과 다시 계산한 지급일·지급 시각을 저장하고, 바꾼 이유를 스냅샷에 남깁니다.
     */
    public int saveReschedule(Reschedule row, LocalDate date, LocalDateTime utcTime, LocalDateTime now) {
        return bank.update("""
            UPDATE bank_settlement_db.seller_settlement_items i
            SET i.qualified_at = ?, i.scheduled_payout_date = ?, i.scheduled_at = ?, i.checked_at = ?,
                i.input_snapshot = JSON_SET(i.input_snapshot,
                    '$.eligibility.qualified_at', ?, '$.schedule.qualified_at', ?,
                    '$.schedule.scheduled_payout_date', ?, '$.schedule.scheduled_at_utc', ?,
                    '$.usage_realign', JSON_OBJECT('action', 'RESCHEDULED_FROM_SERVICE_COMPLETION',
                        'reason', 'SETTLEMENT_REQUIRES_SERVICE_COMPLETION'))
            WHERE i.seller_settlement_item_id = ? AND
            """ + APPROVED_UNPAID,
            row.qualifiedAt(), date, utcTime, now, row.qualifiedAt().toString(), row.qualifiedAt().toString(),
            date.toString(), utcTime.toString(), row.id());
    }
}
