/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 정산 계산 대상과 연결 계약의 수수료율을 조회하고 계산 근거와 금액을 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementCalculationRepository {
    private final JdbcTemplate bank;

    public SettlementCalculationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public record Input(long contractId, String contractVersion, BigDecimal baseAmount, Integer feeBps) {}

    public List<Long> findAfter(long after) {
        return bank.queryForList("""
            SELECT seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items
            WHERE seller_settlement_item_id > ? AND eligibility_status='ELIGIBLE'
              AND approval_status='PENDING' AND calculation_status<>'CALCULATED'
            ORDER BY seller_settlement_item_id LIMIT 250
            """, Long.class, after);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 자격 근거 잠금 이후 동일 연결 계약의 원금과 수수료율을 잠금 조회합니다.
     */
    public Optional<Input> findLocked(long id) {
        return bank.query("""
            SELECT c.contract_id,c.contract_version,o.order_amount_krw,c.fee_bps
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id=i.contract_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id=tr.platform_order_id
            WHERE i.seller_settlement_item_id=? AND i.eligibility_status='ELIGIBLE'
              AND i.approval_status='PENDING' AND i.calculation_status<>'CALCULATED'
            FOR UPDATE
            """, (rs,n) -> new Input(rs.getLong("contract_id"),rs.getString("contract_version"),
                rs.getBigDecimal("order_amount_krw"),rs.getObject("fee_bps",Integer.class)),id)
            .stream().findFirst();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 원금과 양측 지급액 및 반올림·계약 근거를 함께 저장하고 재계산을 방지합니다.
     */
    public void save(long id, Input input, BigDecimal fee, BigDecimal seller, LocalDateTime checkedAt) {
        bank.update("""
            UPDATE bank_settlement_db.seller_settlement_items
            SET settlement_base_amount=?,platform_fee_amount=?,seller_discount_burden_amount=0,
                seller_pg_fee_burden_amount=0,seller_settlement_amount=?,platform_payout_amount=?,
                calculation_status='CALCULATED',calculation_reason=NULL,checked_at=?,
                input_snapshot=JSON_SET(input_snapshot,'$.calculation',JSON_OBJECT(
                    'contract_id',?,'contract_version',?,'base_amount',?,'fee_bps',?,
                    'rounding','HALF_UP','platform_fee_amount',?,'seller_settlement_amount',?,
                    'checked_at',?))
            WHERE seller_settlement_item_id=? AND eligibility_status='ELIGIBLE'
              AND approval_status='PENDING' AND calculation_status<>'CALCULATED'
            """, input.baseAmount(),fee,seller,fee,checkedAt,
            input.contractId(),input.contractVersion(),input.baseAmount(),input.feeBps(),fee,seller,
            checkedAt.toString(),id);
    }

    public void block(long id, String reason) {
        bank.update("""
            UPDATE bank_settlement_db.seller_settlement_items
            SET calculation_status='BLOCKED',calculation_reason=?
            WHERE seller_settlement_item_id=? AND approval_status='PENDING' AND calculation_status<>'CALCULATED'
            """,reason,id);
    }
}
