/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 가능 정산의 잠금 대상을 확인하고 판매자·플랫폼 지급 지시를 원자적으로 생성합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 같은 계좌 묶음 송금을 위해 미완료 지급 지시를 출금·수취 계좌별로 묶어 읽는 조회를 추가했습니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementPayoutInstructionRepository {
    private final JdbcTemplate bank;
    public SettlementPayoutInstructionRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) { this.bank=bank; }
    public record Targets(long orderId,Long depositId,Long sourceAccountId,Long sellerAccountId,Long platformAccountId) {}

    public List<Long> findPayableAfter(long after) {
        return bank.queryForList("""
            SELECT i.seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id=i.seller_settlement_item_id
            WHERE i.seller_settlement_item_id>? AND pc.payout_status='PAYABLE'
              AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                              WHERE pi.seller_settlement_item_id=i.seller_settlement_item_id)
            ORDER BY i.seller_settlement_item_id LIMIT 100
            """,Long.class,after);
    }

    public Optional<Targets> findTargets(long itemId) {
        return bank.query("""
            SELECT o.order_record_id,p.deposit_id,d.account_id,sm.core_account_id AS seller_account,
              sp.core_account_id AS platform_account
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.settlement_request r ON r.request_id=i.request_id
            JOIN bank_settlement_db.platform pl ON pl.platform_id=r.platform_id
            JOIN bank_settlement_db.merchant m ON m.merchant_id=i.merchant_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id=tr.platform_order_id
            LEFT JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id=tr.pg_payment_id
            LEFT JOIN bank_core_db.core_deposit d ON d.deposit_id=p.deposit_id
            LEFT JOIN bank_settlement_db.settlement_account sm ON sm.account_id=m.settlement_account_id
            LEFT JOIN bank_settlement_db.settlement_account sp ON sp.account_id=pl.settlement_account_id
            WHERE i.seller_settlement_item_id=?
            """,(rs,n)->new Targets(rs.getLong(1),rs.getObject(2,Long.class),rs.getObject(3,Long.class),
                rs.getObject(4,Long.class),rs.getObject(5,Long.class)),itemId).stream().findFirst();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 계정계와 같은 주문→입금→계좌 번호 순서로 잠가 지급 지시 생성의 동시 충돌을 줄입니다.
     */
    public boolean lockTargets(Targets targets) {
        if (bank.queryForList("SELECT order_record_id FROM bank_interface_db.interface_platform_order WHERE order_record_id=? FOR UPDATE",Long.class,targets.orderId()).isEmpty()) return false;
        if (targets.depositId()!=null && bank.queryForList("SELECT deposit_id FROM bank_core_db.core_deposit WHERE deposit_id=? FOR UPDATE",Long.class,targets.depositId()).isEmpty()) return false;
        var accounts=Stream.of(targets.sourceAccountId(),targets.sellerAccountId(),targets.platformAccountId())
            .filter(java.util.Objects::nonNull).distinct().sorted().toList();
        if (accounts.isEmpty()) return true;
        return bank.queryForList("SELECT account_id FROM bank_core_db.core_account WHERE account_id IN ("
            +SettlementBatch.placeholders(accounts)+") ORDER BY account_id FOR UPDATE",Long.class,accounts.toArray()).size()==accounts.size();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 선택 기준 시각까지 지급 가능한 항목의 지시를 생성하고 생성 시각은 실제 시각으로 저장합니다.
     */
    public int insertInstructions(long itemId, LocalDateTime asOf) {
        return bank.update("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
             (seller_settlement_item_id,deposit_id,settlement_account_id,from_account_id,to_account_id,
              recipient_type,amount,scheduled_at,status,created_at)
            SELECT i.seller_settlement_item_id,p.deposit_id,sa.account_id,d.account_id,sa.core_account_id,
              recipient.kind,CASE recipient.kind WHEN 'MERCHANT' THEN i.seller_settlement_amount ELSE i.platform_payout_amount END,
              i.scheduled_at,'SCHEDULED',UTC_TIMESTAMP(3)
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.settlement_request r ON r.request_id=i.request_id
            JOIN bank_settlement_db.platform pl ON pl.platform_id=r.platform_id
            JOIN bank_settlement_db.merchant m ON m.merchant_id=i.merchant_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id=tr.pg_payment_id
            JOIN bank_core_db.core_deposit d ON d.deposit_id=p.deposit_id
            JOIN (SELECT 'MERCHANT' AS kind UNION ALL SELECT 'PLATFORM') recipient
            JOIN bank_settlement_db.settlement_account sa ON sa.account_id=CASE recipient.kind
              WHEN 'MERCHANT' THEN m.settlement_account_id ELSE pl.settlement_account_id END
            JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id=i.seller_settlement_item_id
            WHERE i.seller_settlement_item_id=? AND i.approval_status='APPROVED'
              AND i.eligibility_status='ELIGIBLE' AND i.calculation_status='CALCULATED'
              AND pc.payout_status='PAYABLE' AND i.scheduled_at<=?
              AND CASE recipient.kind WHEN 'MERCHANT' THEN i.seller_settlement_amount ELSE i.platform_payout_amount END>0
              AND sa.is_verified=1 AND sa.status='ACTIVE'
            """,itemId,asOf);
    }

    public List<Long> findPendingAfter(long after) {
        return bank.queryForList("""
            SELECT payout_id FROM bank_settlement_db.settlement_payout_instruction
            WHERE payout_id>? AND status IN ('SCHEDULED','RESERVED') ORDER BY payout_id LIMIT 100
            """,Long.class,after);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 미완료(예정·예약) 지급 지시를 같은 출금 계좌·수취 계좌끼리 묶어 지급 지시 번호 순으로 돌려줍니다.
     */
    public List<List<Long>> findPendingGroups() {
        var groups = new java.util.LinkedHashMap<String, List<Long>>();
        bank.query("""
            SELECT payout_id, from_account_id, to_account_id FROM bank_settlement_db.settlement_payout_instruction
            WHERE status IN ('SCHEDULED','RESERVED') ORDER BY to_account_id, from_account_id, payout_id
            """, row -> {
            groups.computeIfAbsent(row.getLong(2) + ":" + row.getLong(3), k -> new java.util.ArrayList<>())
                .add(row.getLong(1));
        });
        return List.copyOf(groups.values());
    }
}
