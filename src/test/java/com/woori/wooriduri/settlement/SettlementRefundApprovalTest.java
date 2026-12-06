/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 실제 MySQL에서 환불 자동 승인이 미입금·미지급 항공·의약품 요청만 승인하는지 검증하고, 끝나면 되돌려 데이터를 바꾸지 않습니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.repository.SettlementRefundApprovalRepository;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SettlementRefundApprovalTest {
    @Autowired SettlementRefundApprovalRepository repository;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;
    @Autowired @Qualifier("bankDataSource") DataSource dataSource;

    private static final String ELIGIBLE = """
        SELECT COUNT(*) FROM bank_settlement_db.settlement_refund rf
        JOIN bank_interface_db.interface_pg_payment pay ON pay.payment_record_id = rf.payment_record_id
        JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
        WHERE rf.status = 'REQUESTED' AND pay.deposit_id IS NULL
          AND (o.platform_id LIKE 'PLT-AIR-%' OR o.platform_id LIKE 'PLT-PHM-%')
          AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.trade_reconciliations tr
              JOIN bank_settlement_db.seller_settlement_items s ON s.trade_reconciliation_id = tr.trade_reconciliation_id
              JOIN bank_settlement_db.settlement_payout_instruction pi ON pi.seller_settlement_item_id = s.seller_settlement_item_id
              WHERE tr.platform_order_id = rf.order_record_id AND pi.status <> 'CANCELED')
        """;

    @Test void approvesOnlyUnremittedUnpaidRequestsAndRollsBack() {
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_refund WHERE status='APPROVED'", Long.class);
        new TransactionTemplate(new JdbcTransactionManager(dataSource)).executeWithoutResult(tx -> {
            long eligible = jdbc.queryForObject(ELIGIBLE, Long.class);
            assertEquals(eligible, repository.approveUnremitted());
            // 다시 실행해도 더 승인할 건이 없다.
            assertEquals(0, repository.approveUnremitted());
            // 승인된 건은 모두 입금 없음·항공/의약품이다.
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_settlement_db.settlement_refund rf
                JOIN bank_interface_db.interface_pg_payment pay ON pay.payment_record_id = rf.payment_record_id
                JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
                WHERE rf.reason = 'AUTO_APPROVED_UNREMITTED'
                  AND (pay.deposit_id IS NOT NULL OR NOT (o.platform_id LIKE 'PLT-AIR-%' OR o.platform_id LIKE 'PLT-PHM-%'))
                """, Long.class));
            tx.setRollbackOnly();
        });
        assertEquals(before, jdbc.queryForObject(
            "SELECT COUNT(*) FROM bank_settlement_db.settlement_refund WHERE status='APPROVED'", Long.class));
    }
}
