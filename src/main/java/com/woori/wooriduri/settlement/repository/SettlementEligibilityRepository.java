/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 정산 자격 근거를 묶음 잠금 조회하고 상태와 계약 스냅샷을 일괄 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementEligibilityRepository {
    private final JdbcTemplate bank;
    public SettlementEligibilityRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) { this.bank = bank; }

    public record Facts(long id, String tradeStatus, boolean revisionCurrent, boolean identityValid,
            boolean participantsActive, boolean contractValid, String source, String event, String days,
            String orderStatus, String completionEvent, LocalDateTime completedAt, LocalDateTime approvedAt,
            String paymentStatus, boolean canceled, boolean held, String refundStatus) {}

    public List<Long> findAfter(long after) {
        return bank.queryForList("""
            SELECT i.seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items i
            WHERE i.seller_settlement_item_id > ? AND i.approval_status = 'PENDING'
              AND i.calculation_status <> 'CALCULATED' AND i.contract_id IS NOT NULL
              AND i.eligibility_status <> 'EXCLUDED'
              AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction p
                              WHERE p.seller_settlement_item_id = i.seller_settlement_item_id)
            ORDER BY i.seller_settlement_item_id LIMIT
            """ + SettlementBatch.SIZE, Long.class, after);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 미승인 항목과 주문·결제·계약 근거를 같은 트랜잭션에서 잠급니다.
     */
    public Optional<Facts> findLocked(long id) {
        return findLocked(List.of(id), false).stream().findFirst();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 승인 직전에 계산 완료 항목의 거래 근거를 잠금 조회하여 재검증합니다.
     */
    public Optional<Facts> findForApproval(long id) {
        return findLocked(List.of(id), true).stream().findFirst();
    }

    public List<Facts> findAllLocked(List<Long> ids) { return findLocked(ids, false); }
    public List<Facts> findAllForApproval(List<Long> ids) { return findLocked(ids, true); }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 항목 번호 순서로 거래·계약 근거를 묶음 잠금 조회하고 승인 전 재검증 범위를 구분합니다.
     */
    private List<Facts> findLocked(List<Long> ids, boolean includeCalculated) {
        if (ids.isEmpty()) return List.of();
        var arguments = new java.util.ArrayList<Object>(ids);
        arguments.add(includeCalculated);
        return bank.query("""
            SELECT i.seller_settlement_item_id, tr.trade_status,
              o.source_revision = CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot,'$.order_revision')) AS UNSIGNED)
                AND p.source_revision = CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot,'$.payment_revision')) AS UNSIGNED) AS revision_current,
              o.pg_id=p.pg_id AND o.pg_payment_id=p.payment_id AND o.platform_id=p.platform_id
                AND o.order_id=p.order_id AND o.currency='KRW' AND p.currency='KRW'
                AND o.order_amount_krw=p.amount_krw AND pl.platform_code=o.platform_id
                AND m.platform_id=pl.platform_id AND m.merchant_code=o.merchant_id AS identity_valid,
              pl.status='ACTIVE' AND m.status='ACTIVE' AS participants_active,
              c.platform_id=pl.platform_id AND c.merchant_id=m.merchant_id
                AND c.status IN ('APPROVED','RETIRED') AND c.reviewed_at IS NOT NULL
                AND c.reviewed_by IS NOT NULL AS contract_valid,
              JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule,'$.trigger_source')) AS trigger_source,
              JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule,'$.event')) AS trigger_event,
              JSON_UNQUOTE(JSON_EXTRACT(c.confirm_rule,'$.days')) AS trigger_days,
              o.order_status, o.completion_event, o.service_completed_at, p.approved_at, p.payment_status,
              o.order_status='CANCELED' OR o.cancel_status='CONFIRMED'
                OR o.canceled_amount_krw>0 OR p.cancel_amount_krw>0 OR p.payment_status='CANCELED' AS canceled,
              o.hold_status<>'CLEAR' OR o.cancel_status NOT IN ('NONE','REJECTED') AS held,
              rf.status AS refund_status
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.settlement_request r ON r.request_id=i.request_id
            JOIN bank_settlement_db.platform pl ON pl.platform_id=r.platform_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id=tr.platform_order_id
            LEFT JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id=tr.pg_payment_id
            LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id=i.merchant_id
            LEFT JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id=i.contract_id
            LEFT JOIN bank_settlement_db.settlement_refund rf ON rf.payment_record_id=p.payment_record_id
            WHERE i.seller_settlement_item_id IN (%s) AND i.approval_status='PENDING'
              AND (? OR i.calculation_status<>'CALCULATED') AND i.contract_id IS NOT NULL
              AND i.eligibility_status<>'EXCLUDED'
              AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                              WHERE pi.seller_settlement_item_id=i.seller_settlement_item_id)
            ORDER BY i.seller_settlement_item_id FOR UPDATE
            """.formatted(SettlementBatch.placeholders(ids)), (rs, n) -> new Facts(rs.getLong(1), rs.getString("trade_status"),
                rs.getBoolean("revision_current"), rs.getBoolean("identity_valid"),
                rs.getBoolean("participants_active"), rs.getBoolean("contract_valid"),
                rs.getString("trigger_source"), rs.getString("trigger_event"), rs.getString("trigger_days"),
                rs.getString("order_status"), rs.getString("completion_event"),
                rs.getObject("service_completed_at", LocalDateTime.class), rs.getObject("approved_at", LocalDateTime.class),
                rs.getString("payment_status"), rs.getBoolean("canceled"), rs.getBoolean("held"),
                rs.getString("refund_status")), arguments.toArray());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 판정 상태와 자격 시각·근거를 저장하며 기존 계약 스냅샷을 보존합니다.
     */
    public record Update(Facts facts, String status, String reason, LocalDateTime qualifiedAt, LocalDateTime checkedAt) {}
    private static final String SAVE_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET eligibility_status=?, eligibility_reason=?, qualified_at=?, calculation_status=?,
                calculation_reason=?, checked_at=?,
                input_snapshot=JSON_SET(input_snapshot,'$.eligibility',JSON_OBJECT(
                  'status',?,'reason',?,'trigger_source',?,'event',?,'days',?,
                  'qualified_at',?,'checked_at',?))
            WHERE seller_settlement_item_id=? AND approval_status='PENDING' AND calculation_status<>'CALCULATED'
            """;

    public void save(Facts facts, String status, String reason, LocalDateTime qualifiedAt, LocalDateTime checkedAt) {
        saveAll(List.of(new Update(facts,status,reason,qualifiedAt,checkedAt)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public void saveAll(List<Update> rows) {
        SettlementBatch.update(bank, SAVE_SQL, rows.stream().map(row -> new Object[]{
            row.status(), row.reason(), row.qualifiedAt(), "ELIGIBLE".equals(row.status()) ? "PENDING" : "BLOCKED", row.reason(), row.checkedAt(), row.status(), row.reason(), row.facts().source(), row.facts().event(), row.facts().days(), row.qualifiedAt() == null ? null : row.qualifiedAt().toString(), row.checkedAt().toString(), row.facts().id()
        }).toList());
    }
}
