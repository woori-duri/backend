/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 승인 근거를 묶음 잠금 조회하고 검증된 항목의 승인·보류를 일괄 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementApprovalRepository {
    private final JdbcTemplate bank;
    private static final String TARGET = """
        i.approval_status='PENDING' AND i.eligibility_status='ELIGIBLE'
        AND i.calculation_status='CALCULATED' AND i.scheduled_payout_date IS NOT NULL
        AND i.scheduled_at IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction p
                        WHERE p.seller_settlement_item_id=i.seller_settlement_item_id)
        """;

    public SettlementApprovalRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) { this.bank = bank; }

    public record Input(long id, long contractId, String version, BigDecimal currentBase, Integer feeBps,
            BigDecimal base, BigDecimal fee, BigDecimal seller, BigDecimal platform,
            BigDecimal discount, BigDecimal pgFee, LocalDateTime qualifiedAt,
            LocalDate payoutDate, LocalDateTime scheduledAt, String cycle, boolean evidenceValid) {}

    public List<Long> findAfter(long after) {
        return bank.queryForList("SELECT i.seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items i "
            + "WHERE i.seller_settlement_item_id>? AND " + TARGET
            + " ORDER BY i.seller_settlement_item_id LIMIT " + SettlementBatch.SIZE,Long.class,after);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 현재 계약·거래와 계산 시 사용한 판본·요율·원본 변경번호를 대조합니다.
     */
    public Optional<Input> findLocked(long id) {
        return findAllLocked(List.of(id)).stream().findFirst();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 기존 상태 보호 조건을 유지하며 항목 번호 순서로 최대 백 건의 근거를 잠금 조회합니다.
     */
    public List<Input> findAllLocked(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return bank.query(("""
            SELECT i.*,c.contract_version,c.fee_bps,c.settlement_cycle,o.order_amount_krw,
              CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.calculation.contract_id')) AS UNSIGNED)=c.contract_id
              AND JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.calculation.contract_version'))=c.contract_version
              AND CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.calculation.fee_bps')) AS UNSIGNED)=c.fee_bps
              AND JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.calculation.rounding'))='HALF_UP'
              AND CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.order_revision')) AS UNSIGNED)=o.source_revision
              AND CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.payment_revision')) AS UNSIGNED)=p.source_revision
              AS evidence_valid
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id=i.contract_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id=tr.platform_order_id
            JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id=tr.pg_payment_id
            WHERE i.seller_settlement_item_id IN (%s) AND
            """ + TARGET + " ORDER BY i.seller_settlement_item_id FOR UPDATE").formatted(SettlementBatch.placeholders(ids)),(rs,n)->new Input(rs.getLong("seller_settlement_item_id"),
            rs.getLong("contract_id"),rs.getString("contract_version"),rs.getBigDecimal("order_amount_krw"),
            rs.getObject("fee_bps",Integer.class),rs.getBigDecimal("settlement_base_amount"),
            rs.getBigDecimal("platform_fee_amount"),rs.getBigDecimal("seller_settlement_amount"),
            rs.getBigDecimal("platform_payout_amount"),rs.getBigDecimal("seller_discount_burden_amount"),
            rs.getBigDecimal("seller_pg_fee_burden_amount"),rs.getObject("qualified_at",LocalDateTime.class),
            rs.getObject("scheduled_payout_date",LocalDate.class),rs.getObject("scheduled_at",LocalDateTime.class),
            rs.getString("settlement_cycle"),rs.getBoolean("evidence_valid")),ids.toArray());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 잠금 검증을 통과한 항목만 자동 승인하고 중복 승인·지급 지시가 있는 항목은 보호합니다.
     */
    public record Approval(long id, LocalDateTime now) {}
    private static final String APPROVE_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET approval_status='APPROVED',approved_at=?,approval_mode='AUTO',checked_at=?,
                input_snapshot=JSON_SET(input_snapshot,'$.approval',JSON_OBJECT(
                    'status','APPROVED','mode','AUTO','approved_at',?))
            WHERE i.seller_settlement_item_id=? AND
            """ + TARGET;

    public int approve(long id, LocalDateTime now) {
        return approveAll(List.of(new Approval(id,now)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public int approveAll(List<Approval> rows) {
        return SettlementBatch.update(bank, APPROVE_SQL, rows.stream().map(row -> new Object[]{
            row.now(),row.now(),row.now().toString(),row.id()
        }).toList());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 승인 실패 사유를 별도 근거로 저장하고 자동 재승인을 방지합니다.
     */
    public record Hold(long id, String reason, LocalDateTime now) {}
    private static final String HOLD_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET approval_status='HELD',checked_at=?,
                input_snapshot=JSON_SET(input_snapshot,'$.approval',JSON_OBJECT(
                    'status','HELD','reason',?,'checked_at',?))
            WHERE i.seller_settlement_item_id=? AND
            """ + TARGET;

    public void hold(long id, String reason, LocalDateTime now) {
        holdAll(List.of(new Hold(id,reason,now)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public void holdAll(List<Hold> rows) {
        SettlementBatch.update(bank, HOLD_SQL, rows.stream().map(row -> new Object[]{
            row.now(),row.reason(),row.now().toString(),row.id()
        }).toList());
    }
}
