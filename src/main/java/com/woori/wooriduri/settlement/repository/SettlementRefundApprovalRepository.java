/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행에 입금되지 않았고 판매자 지급도 없는 항공·의약품 환불 요청을 은행 정산 DB에서 승인 상태로 바꿉니다.
 */
package com.woori.wooriduri.settlement.repository;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementRefundApprovalRepository {
    private final JdbcTemplate bank;

    public SettlementRefundApprovalRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 요청 상태 환불 중 PG가 은행 송금에서 뺐고(입금 없음) 같은 주문의 지급 지시·송금이 하나도 없는 건만 한 번에 승인합니다.
     *       은행에 이미 입금된 결제는 은행 반환이 필요하므로 자동 승인하지 않고 요청 상태로 둡니다.
     */
    public int approveUnremitted() {
        return bank.update("""
            UPDATE bank_settlement_db.settlement_refund rf
            JOIN bank_interface_db.interface_pg_payment pay ON pay.payment_record_id = rf.payment_record_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
            SET rf.status = 'APPROVED', rf.reason = 'AUTO_APPROVED_UNREMITTED', rf.updated_at = UTC_TIMESTAMP(3)
            WHERE rf.status = 'REQUESTED'
              AND pay.deposit_id IS NULL
              AND (o.platform_id LIKE 'PLT-AIR-%' OR o.platform_id LIKE 'PLT-PHM-%')
              AND NOT EXISTS (
                  SELECT 1 FROM bank_settlement_db.trade_reconciliations tr
                  JOIN bank_settlement_db.seller_settlement_items s
                    ON s.trade_reconciliation_id = tr.trade_reconciliation_id
                  JOIN bank_settlement_db.settlement_payout_instruction pi
                    ON pi.seller_settlement_item_id = s.seller_settlement_item_id
                  WHERE tr.platform_order_id = rf.order_record_id AND pi.status <> 'CANCELED')
            """);
    }
}
