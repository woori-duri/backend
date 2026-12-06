/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 연결 계약과 원금을 묶음 잠금 조회하고 수수료·정산액 및 계산 보류를 일괄 저장합니다.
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
            ORDER BY seller_settlement_item_id LIMIT
            """ + SettlementBatch.SIZE, Long.class, after);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 자격 근거 잠금 이후 동일 연결 계약의 원금과 수수료율을 잠금 조회합니다.
     */
    public Optional<Input> findLocked(long id) {
        return findAllLocked(List.of(id)).stream().findFirst().map(LockedInput::input);
    }

    public record LockedInput(long id, Input input) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 기존 상태 보호 조건을 유지하며 항목 번호 순서로 최대 백 건의 근거를 잠금 조회합니다.
     */
    public List<LockedInput> findAllLocked(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return bank.query("""
            SELECT i.seller_settlement_item_id,c.contract_id,c.contract_version,o.order_amount_krw,c.fee_bps
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id=i.contract_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id=tr.platform_order_id
            WHERE i.seller_settlement_item_id IN (%s) AND i.eligibility_status='ELIGIBLE'
              AND i.approval_status='PENDING' AND i.calculation_status<>'CALCULATED'
            ORDER BY i.seller_settlement_item_id FOR UPDATE
            """.formatted(SettlementBatch.placeholders(ids)), (rs,n) -> new LockedInput(rs.getLong("seller_settlement_item_id"), new Input(rs.getLong("contract_id"),rs.getString("contract_version"),
                rs.getBigDecimal("order_amount_krw"),rs.getObject("fee_bps",Integer.class))),ids.toArray());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 원금과 양측 지급액 및 반올림·계약 근거를 함께 저장하고 재계산을 방지합니다.
     */
    public record Update(long id, Input input, BigDecimal fee, BigDecimal seller, LocalDateTime checkedAt) {}
    private static final String SAVE_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET settlement_base_amount=?,platform_fee_amount=?,seller_discount_burden_amount=0,
                seller_pg_fee_burden_amount=0,seller_settlement_amount=?,platform_payout_amount=?,
                calculation_status='CALCULATED',calculation_reason=NULL,checked_at=?,
                input_snapshot=JSON_SET(input_snapshot,'$.calculation',JSON_OBJECT(
                    'contract_id',?,'contract_version',?,'base_amount',?,'fee_bps',?,
                    'rounding','HALF_UP','platform_fee_amount',?,'seller_settlement_amount',?,
                    'checked_at',?))
            WHERE seller_settlement_item_id=? AND eligibility_status='ELIGIBLE'
              AND approval_status='PENDING' AND calculation_status<>'CALCULATED'
            """;

    public void save(long id, Input input, BigDecimal fee, BigDecimal seller, LocalDateTime checkedAt) {
        saveAll(List.of(new Update(id,input,fee,seller,checkedAt)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public void saveAll(List<Update> rows) {
        SettlementBatch.update(bank, SAVE_SQL, rows.stream().map(row -> new Object[]{
            row.input().baseAmount(),row.fee(),row.seller(),row.fee(),row.checkedAt(),row.input().contractId(),row.input().contractVersion(),row.input().baseAmount(),row.input().feeBps(),row.fee(),row.seller(),row.checkedAt().toString(),row.id()
        }).toList());
    }

    public record Block(long id, String reason) {}
    private static final String BLOCK_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET calculation_status='BLOCKED',calculation_reason=?
            WHERE seller_settlement_item_id=? AND approval_status='PENDING' AND calculation_status<>'CALCULATED'
            """;

    public void block(long id, String reason) {
        blockAll(List.of(new Block(id,reason)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public void blockAll(List<Block> rows) {
        SettlementBatch.update(bank, BLOCK_SQL, rows.stream().map(row -> new Object[]{
            row.reason(),row.id()
        }).toList());
    }
}
