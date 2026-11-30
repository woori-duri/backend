/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 최종 목데이터의 취소 주문으로 세 DB의 환불 흐름을 함께 검증합니다.
 */
package com.woori.wooriduri.external;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.woori.wooriduri.corebank.service.CoreRefundService;
import com.woori.wooriduri.external.service.ExternalRefundDeliveryService;
import com.woori.wooriduri.external.service.ExternalRefundImportService;
import com.woori.wooriduri.external.service.ExternalRefundReplyService;
import com.woori.wooriduri.external.service.ExternalTradeImportService;
import com.woori.wooriduri.external.service.PgBatchImportService;
import com.woori.wooriduri.external.service.PgRemittanceImportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "WOORIDURI_REFUND_ISOLATED_DB", matches = "true")
class ExternalRefundMockDataIntegrationTest {
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired @Qualifier("pgJdbcTemplate") JdbcTemplate pg;
    @Autowired @Qualifier("platformJdbcTemplate") JdbcTemplate platform;
    @Autowired ExternalTradeImportService trades;
    @Autowired ExternalRefundImportService refunds;
    @Autowired ExternalRefundReplyService replies;
    @Autowired ExternalRefundDeliveryService delivery;
    @Autowired PgBatchImportService batches;
    @Autowired PgRemittanceImportService remittances;
    @Autowired CoreRefundService coreRefund;
    @Autowired com.woori.wooriduri.corebank.service.CoreTransferService coreTransfer;
    @Autowired ObjectMapper json;

    @Test
    void verifiesThreeRefundPathsWithSourceDatabases() {
        assertEquals(1000, trades.collect().orders());
        var cases = bank.query("""
            SELECT o.order_record_id, p.payment_record_id, p.pg_id, p.payment_id, p.platform_id,
                   p.order_id, p.pg_merchant_id, p.amount_krw, o.source_message_id
            FROM bank_interface_db.interface_platform_order o
            JOIN bank_interface_db.interface_pg_payment p ON p.platform_id = o.platform_id
              AND p.order_id = o.order_id AND p.pg_id = o.pg_id AND p.payment_id = o.pg_payment_id
            WHERE o.cancel_status = 'REQUESTED' AND p.amount_krw = o.order_amount_krw
            ORDER BY o.order_id LIMIT 3
            """, (rs, i) -> new Case(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getBigDecimal(8), rs.getLong(9)));
        assertEquals(3, cases.size());
        var before = cases.get(0);
        var returned = cases.get(1);
        var paid = cases.get(2);

        // 취소 이전 주문 상태로 실제 지급한 뒤 원천 취소 요청을 다시 수집한다.
        long returnedDeposit = depositAndReconcile(returned);
        long paidDeposit = depositAndReconcile(paid);
        changeCancellation(paid, "NONE");
        trades.collect();
        long payoutId = preparePayout(paid, paidDeposit);
        assertEquals("SUCCEEDED", coreTransfer.execute("integration-settlement",
            "mock-payout-" + payoutId, Long.toString(payoutId)).status());
        changeCancellation(paid, "REQUESTED");
        trades.collect();
        refunds.collectRequests();
        long beforeId = refundId(before);
        long returnedId = refundId(returned);
        long paidId = refundId(paid);
        assertEquals("REJECTED", status(paidId));
        assertEquals("REFUND_ALREADY_PAID", bank.queryForObject("""
            SELECT reason FROM bank_settlement_db.settlement_refund WHERE refund_id = ?
            """, String.class, paidId));

        // 미입금 건은 PG의 별도 배치 제외 전문과 고객 환불 결과를 수집한다.
        approve(beforeId);
        event(before, "REFUND_RESULT", "before-result", outcome(before, "SUCCEEDED"));
        refunds.collectResults();
        assertEquals("APPROVED", status(beforeId));
        event(before, "REFUND_REMITTANCE_EXCLUDED", "before-exclusion", outcome(before, "EXCLUDED"));
        refunds.collectResults();
        refunds.collectResults();
        assertEquals("COMPLETED", status(beforeId));

        // 입금된 건은 실제 계정계 반환 서비스를 거쳐 PG DB에 반환 회신을 전달한다.
        approve(returnedId);
        coreRefund.execute("integration-settlement", "mock-refund-" + returnedId, Long.toString(returnedId));
        assertEquals("BANK_RETURNED", status(returnedId));
        replies.enqueue();
        assertEquals(2, delivery.deliver().acknowledged());
        assertEquals(0, delivery.deliver().acknowledged());
        assertEquals(1, inbox(pg, "pg_db", returnedId + ":BANK_RETURNED", "BANK_RETURNED"));
        assertEquals(1, inbox(platform, "platform_db", paidId + ":REJECTED", "REJECTED"));
        assertEquals(0, inbox(pg, "pg_db", beforeId + ":BANK_RETURNED", "BANK_RETURNED"));
        assertEquals(0, inbox(pg, "pg_db", paidId + ":BANK_RETURNED", "BANK_RETURNED"));
        event(returned, "REFUND_RESULT", "after-result", outcome(returned, "SUCCEEDED"));
        refunds.collectResults();
        assertEquals("COMPLETED", status(returnedId));

        assertEquals(0, count("core_refund", beforeId));
        assertEquals(0, count("core_ledger_entry", beforeId));
        // 지급 ID로 실제 지급 원장을 읽고, 환불 ID로 반환 원장을 따로 확인한다.
        var paidLedger = bank.queryForList("""
            SELECT CONCAT(entry_side, ':', amount) FROM bank_core_db.core_ledger_entry
            WHERE transfer_payout_id = ? ORDER BY entry_id
            """, String.class, payoutId);
        assertEquals(List.of("DEBIT:1000", "CREDIT:1000"), paidLedger);
        System.out.printf("지급 후 취소 검증: 입금 ID %d, 지급 ID %d, 환불 ID %d, 지급 원장 %s, 반환 원장 %d%n",
            paidDeposit, payoutId, paidId, paidLedger, count("core_ledger_entry", paidId));
        assertEquals(0, count("core_refund", paidId));
        assertEquals(0, count("core_ledger_entry", paidId));
        assertEquals(1, count("core_refund", returnedId));
        assertEquals(List.of("DEBIT:" + returned.amount(), "CREDIT:" + returned.amount()), bank.queryForList("""
            SELECT CONCAT(entry_side, ':', amount) FROM bank_core_db.core_ledger_entry
            WHERE refund_id = ? ORDER BY entry_id
            """, String.class, returnedId));
        assertEquals(returned.amount(), bank.queryForObject("""
            SELECT returned_amount FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, BigDecimal.class, returnedDeposit));
        System.out.printf("환불 검증: 입금 전 %s, 입금 후 %s (%s원), 지급 후 거절 %s%n",
            before.order(), returned.order(), returned.amount(), paid.order());
    }

    private long depositAndReconcile(Case c) {
        String batch = "MOCK-" + c.payment();
        String ref = "BANK-" + c.payment();
        String account = pg.queryForObject("""
            SELECT bank_fund_account_ref FROM pg_db.pg_merchant WHERE pg_id = ? AND pg_merchant_id = ?
            """, String.class, c.pg(), c.mid());
        event(c, "PG_DEPOSIT", batch, Map.of("pg_id", c.pg(), "batch_id", batch, "platform_code", c.platform(),
            "mid", c.mid(), "account_ref", account, "currency", "KRW", "declared_count", 1,
            "declared_amount", c.amount().toPlainString(), "items", List.of(Map.of("payment_id", c.payment(),
                "statement_amount", c.amount().toPlainString(), "statement_fee", "0"))));
        event(c, "PG_REMITTANCE_COMPLETED", ref, Map.of("pg_id", c.pg(), "batch_id", batch,
            "bank_transaction_ref", ref, "account_ref", account, "amount", c.amount().toPlainString(), "currency", "KRW"));
        batches.collect();
        remittances.collect();

        // 팀 정산계 대신 검증에 필요한 대사 완료·결제 귀속 결과만 준비한다.
        long deposit = bank.queryForObject("""
            SELECT deposit_id FROM bank_core_db.core_deposit WHERE bank_transaction_ref = ?
            """, Long.class, ref);
        long batchId = bank.queryForObject("""
            SELECT batch_record_id FROM bank_interface_db.interface_pg_batch WHERE pg_id = ? AND batch_id = ?
            """, Long.class, c.pg(), batch);
        bank.update("""
            UPDATE bank_core_db.core_deposit d JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id = ?
            SET d.manifest_message_id = b.message_id, d.reconciliation_status = 'MATCHED' WHERE d.deposit_id = ?
            """, batchId, deposit);
        bank.update("""
            UPDATE bank_interface_db.interface_pg_payment SET deposit_id = ?, allocated_amount = amount_krw
            WHERE payment_record_id = ?
            """, deposit, c.paymentId());
        bank.update("""
            INSERT INTO bank_settlement_db.pg_deposit_reconciliations
                (batch_record_id, statement_pg_payout_amount, verified_bank_deposit_amount, core_posted_amount,
                 deposit_status, source_evidence, checked_at, deposit_id)
            VALUES (?, ?, ?, ?, 'MATCHED', JSON_OBJECT(), UTC_TIMESTAMP(3), ?)
            """, batchId, c.amount(), c.amount(), c.amount(), deposit);
        bank.update("""
            INSERT INTO bank_settlement_db.pg_settlement_reconciliations
                (batch_item_id, calculated_pg_expected_amount, statement_pg_settlement_amount,
                 calculated_pg_fee_amount, statement_pg_fee_amount, status, input_snapshot, checked_at, payment_record_id)
            SELECT batch_item_id, ?, ?, 0, 0, 'MATCHED', JSON_OBJECT(), UTC_TIMESTAMP(3), ?
            FROM bank_interface_db.interface_pg_batch_item WHERE batch_record_id = ?
            """, c.amount(), c.amount(), c.paymentId(), batchId);
        return deposit;
    }

    private void changeCancellation(Case c, String next) {
        assertEquals(1, platform.update("""
            UPDATE platform_db.platform_trade t JOIN platform_db.platform_company p ON p.platform_key = t.platform_key
            SET t.status = 'COMPLETED', t.cancel_status = ?, t.source_revision = t.source_revision + 1
            WHERE p.platform_code = ? AND t.order_id = ?
            """, next, c.platform(), c.order()));
    }

    private long preparePayout(Case c, long deposit) {
        // 팀 정산계의 테스트 대사·승인·지시를 준비한다. 지급 상태와 원장은 계정계가 직접 기록한다.
        long platformId = bank.queryForObject("""
            SELECT platform_id FROM bank_settlement_db.platform WHERE platform_code = ?
            """, Long.class, c.platform());
        bank.update("""
            INSERT INTO bank_settlement_db.settlement_request
                (message_id, platform_id, external_request_id, received_at, status)
            VALUES (?, ?, ?, UTC_TIMESTAMP(3), 'COMPLETED')
            """, c.messageId(), platformId, "MOCK-PAID-" + c.payment());
        bank.update("""
            INSERT INTO bank_settlement_db.trade_reconciliations
                (platform_order_id, pg_payment_id, trade_status, platform_pg_expected_amount, pg_approved_amount,
                 platform_pg_cancelled_amount, pg_cancelled_amount, input_snapshot, checked_at)
            VALUES (?, ?, 'MATCHED', ?, ?, 0, 0, JSON_OBJECT(), UTC_TIMESTAMP(3))
            """, c.orderId(), c.paymentId(), c.amount(), c.amount());
        bank.update("""
            INSERT INTO bank_settlement_db.industry_template
                (industry_id, version, status, recipients, fee_policy, confirm_rule, settlement_cycle,
                 refund_policy, custom_fields, law_refs)
            SELECT industry_id, 'REFUND-TEST', 'DRAFT', JSON_OBJECT(), JSON_OBJECT(), JSON_OBJECT(),
                   JSON_OBJECT(), JSON_OBJECT(), JSON_OBJECT(), JSON_ARRAY()
            FROM bank_settlement_db.platform WHERE platform_id = ?
            """, platformId);
        bank.update("""
            INSERT INTO bank_settlement_db.platform_template
                (platform_id, industry_template_id, version, status, override_fields, final_fields, hold_policy, created_at)
            SELECT p.platform_id, t.template_id, 'REFUND-TEST', 'DRAFT', JSON_OBJECT(), JSON_OBJECT(),
                   JSON_OBJECT(), UTC_TIMESTAMP(3)
            FROM bank_settlement_db.platform p JOIN bank_settlement_db.industry_template t ON t.industry_id = p.industry_id
            WHERE p.platform_id = ? AND t.version = 'REFUND-TEST'
            """, platformId);
        bank.update("""
            INSERT INTO bank_settlement_db.platform_merchant_contract
                (platform_id, platform_template_id, contract_version, file_ref, source_text, created_at, status, effective_from)
            SELECT platform_id, platform_template_id, 'REFUND-TEST', 'mock', 'mock', UTC_TIMESTAMP(3), 'DRAFT', UTC_DATE()
            FROM bank_settlement_db.platform_template WHERE platform_id = ? AND version = 'REFUND-TEST'
            """, platformId);
        assertEquals(1, bank.update("""
            INSERT INTO bank_settlement_db.seller_settlement_items
                (trade_reconciliation_id, request_id, contract_id, merchant_id, eligibility_status, calculation_status,
                 input_snapshot, checked_at, approval_status, approval_mode, approved_at, scheduled_at,
                 scheduled_payout_date, settlement_base_amount, platform_fee_amount, seller_discount_burden_amount,
                 seller_pg_fee_burden_amount, seller_settlement_amount, platform_payout_amount)
            SELECT tr.trade_reconciliation_id, r.request_id, c.contract_id, m.merchant_id, 'ELIGIBLE', 'CALCULATED',
                   JSON_OBJECT(), UTC_TIMESTAMP(3), 'APPROVED', 'MANUAL',
                   UTC_TIMESTAMP() - INTERVAL 2 HOUR, UTC_TIMESTAMP() - INTERVAL 1 HOUR,
                   UTC_DATE(), ?, 1000, 0, 0, ? - 1000, 1000
            FROM bank_settlement_db.trade_reconciliations tr
            JOIN bank_settlement_db.settlement_request r ON r.message_id = ?
            JOIN bank_settlement_db.platform_merchant_contract c ON c.platform_id = r.platform_id
                 AND c.contract_version = 'REFUND-TEST'
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
            JOIN bank_settlement_db.merchant m ON m.platform_id = r.platform_id AND m.merchant_code = o.merchant_id
            WHERE tr.platform_order_id = ?
            """, c.amount(), c.amount(), c.messageId(), c.orderId()));
        bank.update("""
            INSERT INTO bank_settlement_db.settlement_account
                (owner_type, bank_code, bank_name, account_number, account_holder, is_verified, status, platform_id, core_account_id, created_at)
            SELECT 'PLATFORM', 'MOCK', 'Mock Bank', account_number, holder_name, 1, 'ACTIVE', ?, account_id, UTC_TIMESTAMP(3)
            FROM bank_core_db.core_account WHERE owner_type = 'PLATFORM' AND owner_ref = CAST(? AS CHAR)
            """, platformId, platformId);
        bank.update("""
            UPDATE bank_settlement_db.platform p JOIN bank_settlement_db.settlement_account a ON a.platform_id = p.platform_id
            SET p.settlement_account_id = a.account_id, p.status = 'ACTIVE' WHERE p.platform_id = ?
            """, platformId);
        assertEquals(1, bank.update("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, created_at)
            SELECT s.seller_settlement_item_id, d.deposit_id, a.account_id, d.account_id, a.core_account_id,
                   'PLATFORM', 1000, UTC_TIMESTAMP(3) - INTERVAL 1 HOUR, 'SCHEDULED', UTC_TIMESTAMP(3)
            FROM bank_settlement_db.seller_settlement_items s
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = s.trade_reconciliation_id
            JOIN bank_settlement_db.settlement_account a ON a.platform_id = ?
            JOIN bank_core_db.core_deposit d ON d.deposit_id = ?
            WHERE tr.platform_order_id = ?
            """, platformId, deposit, c.orderId()));
        return bank.queryForObject("""
            SELECT i.payout_id FROM bank_settlement_db.settlement_payout_instruction i
            JOIN bank_settlement_db.seller_settlement_items s ON s.seller_settlement_item_id = i.seller_settlement_item_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = s.trade_reconciliation_id
            WHERE tr.platform_order_id = ?
            """, Long.class, c.orderId());
    }

    private Map<String, String> outcome(Case c, String status) {
        return Map.of("pg_id", c.pg(), "platform_code", c.platform(), "payment_id", c.payment(),
            "order_id", c.order(), "currency", "KRW", "amount", c.amount().toPlainString(), "status", status);
    }

    private void event(Case c, String type, String reference, Map<String, ?> payload) {
        String body = json.writeValueAsString(payload);
        assertEquals(1, pg.update("""
            INSERT INTO pg_db.pg_outbox
                (message_id, merchant_key, message_type, payload, payload_hash, status, created_at)
            SELECT ?, merchant_key, ?, ?, SHA2(?, 256), 'PENDING', UTC_TIMESTAMP(3)
            FROM pg_db.pg_merchant WHERE pg_id = ? AND pg_merchant_id = ?
            """, reference, type, body, body, c.pg(), c.mid()));
    }

    private long refundId(Case c) {
        return bank.queryForObject("""
            SELECT refund_id FROM bank_settlement_db.settlement_refund WHERE payment_record_id = ?
            """, Long.class, c.paymentId());
    }

    private void approve(long id) {
        assertEquals(1, bank.update("""
            UPDATE bank_settlement_db.settlement_refund SET status = 'APPROVED'
            WHERE refund_id = ? AND status = 'REQUESTED'
            """, id));
    }

    private String status(long id) {
        return bank.queryForObject("SELECT status FROM bank_settlement_db.settlement_refund WHERE refund_id = ?",
            String.class, id);
    }

    private int count(String table, long refund) {
        return bank.queryForObject("SELECT COUNT(*) FROM bank_core_db." + table + " WHERE refund_id = ?",
            Integer.class, refund);
    }

    private int inbox(JdbcTemplate db, String schema, String ref, String status) {
        return db.queryForObject("SELECT COUNT(*) FROM " + schema
            + ".bank_refund_reply_inbox WHERE external_id = ? AND payload->>'$.status' = ?", Integer.class, ref, status);
    }

    private record Case(long orderId, long paymentId, String pg, String payment, String platform, String order,
                        String mid, BigDecimal amount, long messageId) {}
}
