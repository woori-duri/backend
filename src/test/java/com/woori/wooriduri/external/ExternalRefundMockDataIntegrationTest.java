/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 격리된 7-2 목데이터로 PG 입금, 계좌 조회, 지급, 환불 연동을 검증합니다.
 */
/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 강화된 지급 재검증에 맞춰 합성 승인·대사 fixture에 실제 수집 버전 증거를 저장합니다.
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
    @Autowired com.woori.wooriduri.external.service.MockPgCustomerRefundService mockPg;
    @Autowired ExternalRefundDeliveryService delivery;
    @Autowired PgBatchImportService batches;
    @Autowired PgRemittanceImportService remittances;
    @Autowired CoreRefundService coreRefund;
    @Autowired com.woori.wooriduri.corebank.service.CoreTransferService coreTransfer;
    @Autowired ObjectMapper json;

    @Test
    void verifiesThreeRefundPathsWithSourceDatabases() {
        // 목데이터 건수는 명세 판본마다 바뀌므로 원천 DB 건수와 비교한다.
        assertEquals(sourceTradeCount(), trades.collect().orders());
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
        if (encryptedFixture()) {
            bank.update("UPDATE bank_settlement_db.platform SET status = 'ACTIVE' WHERE platform_code = ?", paid.platform());
        }
        long payoutId = preparePayout(paid, paidDeposit, encryptedFixture());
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
        // 수동 PG 결과 대신 실제 모의 PG가 반환 회신을 읽도록 한다.
        assertEquals("BANK_RETURNED", status(returnedId));
        var runner = new ExternalRefundImportRunner(refunds, replies, delivery, mockPg, true);
        runner.run(new org.springframework.boot.DefaultApplicationArguments());
        runner.run(new org.springframework.boot.DefaultApplicationArguments());
        assertEquals("COMPLETED", status(returnedId));
        assertEquals(1, pg.queryForObject("""
            SELECT COUNT(*) FROM pg_db.pg_outbox
            WHERE message_type = 'REFUND_RESULT' AND message_id LIKE 'MOCK-CUSTOMER-REFUND:%'
              AND payload->>'$.status' = 'SUCCEEDED' AND payload->>'$.payment_id' = ?
            """, Integer.class, returned.payment()));
        assertEquals(1, pg.queryForObject("""
            SELECT COUNT(*) FROM pg_db.pg_outbox WHERE message_id LIKE 'MOCK-CUSTOMER-REFUND:%'
            """, Integer.class));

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

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 암호화 목데이터에서 PG 전문의 계좌 일치, 중복 입금 방지, 잘못된 계좌 거절을 확인합니다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "WOORIDURI_ENCRYPTED_PG_IMPORT_TEST", matches = "true")
    void importsPgRemittanceWithEncryptedBankAccounts() {
        var c = pg.query("""
            SELECT t.pg_id, t.payment_id, m.platform_code, t.order_ref, m.pg_merchant_id, t.amount_krw
            FROM pg_db.pg_transaction t JOIN pg_db.pg_merchant m ON m.merchant_key = t.merchant_key
            WHERE t.status = 'APPROVED' ORDER BY t.transaction_id LIMIT 1
            """, (rs, i) -> new Case(0, 0, rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getBigDecimal(6), 0)).getFirst();
        String account = pg.queryForObject("""
            SELECT bank_fund_account_ref FROM pg_db.pg_merchant WHERE pg_id = ? AND pg_merchant_id = ?
            """, String.class, c.pg(), c.mid());

        // 원천 등록과 전문에 같은 잘못된 번호를 넣는다. 은행 등록 HMAC 대조 단계에서 막혀야 한다.
        String wrong = "SIM-HMAC-NEGATIVE-TEST";
        pg.update("""
            UPDATE pg_db.pg_merchant SET bank_fund_account_ref = ? WHERE pg_id = ? AND pg_merchant_id = ?
            """, wrong, c.pg(), c.mid());
        insertAccountLookupEvents(c, wrong, "WRONG");
        assertEquals(1, batches.collect().rejected());
        assertEquals(1, remittances.collect().rejected());
        // 입금하지 못한 송금은 다음 수집에서 다시 시도한다.
        assertEquals(1, remittances.collect().rejected());
        assertEquals(0L, bank.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit", Long.class));

        // 테스트 전용 잘못된 전문을 지우고 원천 등록을 복구한 다음 정상 전문을 넣는다.
        pg.update("DELETE FROM pg_db.pg_outbox WHERE message_id IN ('HMAC-BATCH-WRONG', 'HMAC-BANK-WRONG')");
        pg.update("""
            UPDATE pg_db.pg_merchant SET bank_fund_account_ref = ? WHERE pg_id = ? AND pg_merchant_id = ?
            """, account, c.pg(), c.mid());
        insertAccountLookupEvents(c, account, "VALID");
        assertEquals(1, batches.collect().applied());
        assertEquals(1, remittances.collect().accepted());
        // 이미 처리한 명세와 송금은 다시 처리하지 않는다.
        assertEquals(0, batches.collect().applied());
        assertEquals(0, remittances.collect().accepted());

        assertEquals(1L, bank.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit", Long.class));
        assertEquals(c.amount(), bank.queryForObject("""
            SELECT amount FROM bank_core_db.core_deposit WHERE bank_transaction_ref = 'HMAC-BANK-VALID'
            """, BigDecimal.class));
        assertEquals(List.of("DEBIT:" + c.amount(), "CREDIT:" + c.amount()), bank.queryForList("""
            SELECT CONCAT(l.entry_side, ':', l.amount)
            FROM bank_core_db.core_ledger_entry l JOIN bank_core_db.core_deposit d ON d.deposit_id = l.deposit_id
            WHERE d.bank_transaction_ref = 'HMAC-BANK-VALID' ORDER BY l.entry_id
            """, String.class));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 암호화 목데이터로 실제 계좌 상세 응답에 전체 마스킹이 적용되는지 확인합니다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "WOORIDURI_ENCRYPTED_PG_IMPORT_TEST", matches = "true")
    void hidesEncryptedAccountNumberInAccountQuery(
            @Autowired com.woori.wooriduri.corebank.service.CoreAccountQueryService accountQuery) throws Exception {
        var account = bank.queryForMap("""
            SELECT account_id, balance FROM bank_core_db.core_account
            WHERE OCTET_LENGTH(account_number) > 28 AND OCTET_LENGTH(account_number_hmac) = 32
            ORDER BY account_id LIMIT 1
            """);
        String accountId = account.get("account_id").toString();
        // 로그인 외부 연동 없이 컨트롤러에 권한이 있는 호출을 전달하고 실제 MySQL을 조회한다.
        var controller = new com.woori.wooriduri.corebank.controller.CoreAccountQueryController(accountQuery);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
            .get("/api/core/accounts/{id}", accountId).with(http -> {
                http.setUserPrincipal(() -> "integration-operator");
                http.addUserRole("BANK_OPERATOR");
                return http;
            });
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        var body = json.readTree(response.getContentAsString());
        assertEquals(accountId, body.path("account_id").asText());
        assertEquals("********", body.path("account_number").asText());
        assertEquals(((BigDecimal) account.get("balance")).toPlainString(), body.path("balance").asText());
    }

    private void insertAccountLookupEvents(Case c, String account, String suffix) {
        String batch = "HMAC-BATCH-" + suffix;
        String ref = "HMAC-BANK-" + suffix;
        event(c, "PG_DEPOSIT", batch, Map.of("pg_id", c.pg(), "batch_id", batch, "platform_code", c.platform(),
            "mid", c.mid(), "account_ref", account, "currency", "KRW", "declared_count", 1,
            "declared_amount", c.amount().toPlainString(), "items", List.of(Map.of("payment_id", c.payment(),
                "statement_amount", c.amount().toPlainString(), "statement_fee", "0"))));
        event(c, "PG_REMITTANCE_COMPLETED", ref, Map.of("pg_id", c.pg(), "batch_id", batch,
            "bank_transaction_ref", ref, "account_ref", account, "amount", c.amount().toPlainString(),
            "currency", "KRW"));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 암호화된 계좌로 미활성 플랫폼 차단, 입점사·플랫폼 분할 지급, 잔액과 중복 방지를 검증합니다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "WOORIDURI_ENCRYPTED_PG_IMPORT_TEST", matches = "true")
    void settlesPaymentWithEncryptedBankAccounts() {
        var collected = trades.collect();
        org.junit.jupiter.api.Assertions.assertTrue(collected.orders() > 0);
        assertEquals(sourcePaymentCount(), collected.payments());
        var c = findPayableEncryptedCase("");

        // 기존 외부 전문 수집과 계정계 입금을 실제로 호출한다. 정산 승인과 수수료는 검증용 값이다.
        long deposit = depositAndReconcile(c);
        assertEquals(List.of("DEBIT:" + c.amount(), "CREDIT:" + c.amount()), bank.queryForList("""
            SELECT CONCAT(entry_side, ':', amount) FROM bank_core_db.core_ledger_entry
            WHERE deposit_id = ? ORDER BY entry_id
            """, String.class, deposit));
        long payout = preparePayout(c, deposit, true);
        var ids = bank.queryForMap("""
            SELECT from_account_id, to_account_id FROM bank_settlement_db.settlement_payout_instruction
            WHERE payout_id = ?
            """, payout);
        long from = ((Number) ids.get("from_account_id")).longValue();
        long to = ((Number) ids.get("to_account_id")).longValue();
        BigDecimal beforeFrom = encryptedAccountBalance(from);
        BigDecimal beforeTo = encryptedAccountBalance(to);

        // 미활성 플랫폼은 지급이 차단된다. 7-2 목데이터는 플랫폼이 이미 활성이라 격리 DB에서 정지 상태를 먼저 만든다.
        assertEquals(1, bank.update("""
            UPDATE bank_settlement_db.platform SET status = 'SUSPENDED' WHERE platform_code = ?
            """, c.platform()));
        var blocked = org.junit.jupiter.api.Assertions.assertThrows(
            com.woori.wooriduri.corebank.service.CoreDepositException.class,
            () -> coreTransfer.execute("integration-settlement", "encrypted-payout-" + payout, Long.toString(payout)));
        assertEquals("ACCOUNT_NOT_PAYABLE", blocked.code());
        assertEquals(beforeFrom, encryptedAccountBalance(from));
        assertEquals(beforeTo, encryptedAccountBalance(to));
        assertEquals(1, bank.update("""
            UPDATE bank_settlement_db.platform SET status = 'ACTIVE' WHERE platform_code = ?
            """, c.platform()));

        var merchant = prepareEncryptedMerchantPayout(payout);
        long merchantPayout = ((Number) merchant.get("payout_id")).longValue();
        long merchantAccount = ((Number) merchant.get("to_account_id")).longValue();
        BigDecimal beforeMerchant = encryptedAccountBalance(merchantAccount);
        BigDecimal platformAmount = BigDecimal.valueOf(1000);
        BigDecimal merchantAmount = c.amount().subtract(platformAmount);

        // 각 지시를 두 번 호출해도 지급과 원장은 한 번씩만 반영되어야 한다.
        for (long instruction : List.of(payout, merchantPayout)) {
            for (int attempt = 0; attempt < 2; attempt++) {
                assertEquals("SUCCEEDED", coreTransfer.execute("integration-settlement",
                    "encrypted-payout-" + instruction, Long.toString(instruction)).status());
            }
        }
        assertEquals(beforeFrom.subtract(c.amount()), encryptedAccountBalance(from));
        assertEquals(beforeTo.add(platformAmount), encryptedAccountBalance(to));
        assertEquals(beforeMerchant.add(merchantAmount), encryptedAccountBalance(merchantAccount));
        assertEquals(List.of("DEBIT:1000", "CREDIT:1000", "DEBIT:" + merchantAmount, "CREDIT:" + merchantAmount),
            bank.queryForList("""
                SELECT CONCAT(entry_side, ':', amount) FROM bank_core_db.core_ledger_entry
                WHERE transfer_payout_id IN (?, ?) ORDER BY entry_id
                """, String.class, payout, merchantPayout));
        assertEquals(2L, bank.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_transfer", Long.class));
        System.out.printf("암호화 계좌 분할 지급: 입금 %s원, 플랫폼 %s원, 입점사 %s원, 지급 원장 4행%n",
            c.amount(), platformAmount, merchantAmount);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 입점사 또는 플랫폼 한쪽에만 실제 지급한 뒤 취소와 반환이 차단되는지 확인합니다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "WOORIDURI_ENCRYPTED_PG_IMPORT_TEST", matches = "true")
    void rejectsCancellationAfterEitherRecipientWasPaid() {
        trades.collect();
        var platformOnly = findPayableEncryptedCase("");
        verifyCancellationAfterSinglePayout(platformOnly, false);
        verifyCancellationAfterSinglePayout(findPayableEncryptedCase(platformOnly.platform()), true);
    }

    private Case findPayableEncryptedCase(String excludedPlatform) {
        return bank.query("""
            SELECT o.order_record_id, p.payment_record_id, p.pg_id, p.payment_id, p.platform_id,
                   p.order_id, p.pg_merchant_id, p.amount_krw, o.source_message_id
            FROM bank_interface_db.interface_platform_order o
            JOIN bank_interface_db.interface_pg_payment p ON p.platform_id = o.platform_id
              AND p.order_id = o.order_id AND p.pg_id = o.pg_id AND p.payment_id = o.pg_payment_id
            JOIN bank_settlement_db.platform pl ON pl.platform_code = o.platform_id
            JOIN bank_settlement_db.settlement_account a ON a.account_id = pl.settlement_account_id
            JOIN bank_core_db.core_account ca ON ca.account_id = a.core_account_id
            JOIN bank_settlement_db.merchant m ON m.platform_id = pl.platform_id AND m.merchant_code = o.merchant_id
            JOIN bank_settlement_db.settlement_account ma ON ma.account_id = m.settlement_account_id
            JOIN bank_core_db.core_account mc ON mc.account_id = ma.core_account_id
            WHERE pl.platform_code <> ? AND ma.owner_type = 'MERCHANT' AND ma.is_verified = 1 AND ma.status = 'ACTIVE'
              AND mc.owner_type = 'MERCHANT' AND mc.status = 'ACTIVE'
              AND m.external_merchant_id <> m.merchant_code
              AND o.order_status = 'COMPLETED' AND o.cancel_status = 'NONE' AND o.hold_status = 'CLEAR'
              AND p.payment_status = 'APPROVED' AND p.amount_krw = o.order_amount_krw
              AND p.amount_krw > 1000 AND a.is_verified = 1 AND a.status = 'ACTIVE'
              AND ca.owner_type = 'PLATFORM' AND ca.status = 'ACTIVE'
            ORDER BY o.order_record_id LIMIT 1
            """, (rs, i) -> new Case(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getBigDecimal(8), rs.getLong(9)), excludedPlatform).getFirst();
    }

    private Map<String, Object> prepareEncryptedMerchantPayout(long payout) {
        // 원본 시드의 검증 계좌를 사용하고, 테스트에서만 해당 상점을 활성화한다.
        assertEquals(1, bank.update("""
            UPDATE bank_settlement_db.merchant m
            JOIN bank_settlement_db.seller_settlement_items s ON s.merchant_id = m.merchant_id
            JOIN bank_settlement_db.settlement_payout_instruction i ON i.seller_settlement_item_id = s.seller_settlement_item_id
            SET m.status = 'ACTIVE' WHERE i.payout_id = ?
            """, payout));
        assertEquals(1, bank.update("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, created_at)
            SELECT s.seller_settlement_item_id, i.deposit_id, a.account_id, i.from_account_id, a.core_account_id,
                   'MERCHANT', s.seller_settlement_amount, i.scheduled_at, 'SCHEDULED', UTC_TIMESTAMP(3)
            FROM bank_settlement_db.settlement_payout_instruction i
            JOIN bank_settlement_db.seller_settlement_items s ON s.seller_settlement_item_id = i.seller_settlement_item_id
            JOIN bank_settlement_db.merchant m ON m.merchant_id = s.merchant_id
            JOIN bank_settlement_db.settlement_account a ON a.account_id = m.settlement_account_id
            WHERE i.payout_id = ?
            """, payout));
        return bank.queryForMap("""
            SELECT m.payout_id, m.to_account_id
            FROM bank_settlement_db.settlement_payout_instruction m
            JOIN bank_settlement_db.settlement_payout_instruction p ON p.seller_settlement_item_id = m.seller_settlement_item_id
            WHERE p.payout_id = ? AND m.recipient_type = 'MERCHANT'
            """, payout);

    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 한 수취인의 지급만 실행하고 같은 주문의 취소를 두 번 수집해 결과를 확인합니다.
     */
    private void verifyCancellationAfterSinglePayout(Case c, boolean merchantOnly) {
        long deposit = depositAndReconcile(c);
        long platformPayout = preparePayout(c, deposit, true);
        long merchantPayout = ((Number) prepareEncryptedMerchantPayout(platformPayout).get("payout_id")).longValue();
        bank.update("UPDATE bank_settlement_db.platform SET status = 'ACTIVE' WHERE platform_code = ?", c.platform());
        long paid = merchantOnly ? merchantPayout : platformPayout;
        long unpaid = merchantOnly ? platformPayout : merchantPayout;
        assertEquals("SUCCEEDED", coreTransfer.execute("integration-settlement",
            "one-side-" + paid, Long.toString(paid)).status());

        // 실제 지급이 끝난 다음에만 플랫폼 DB에서 취소 요청을 생성한다.
        assertEquals(1, platform.update("""
            UPDATE platform_db.platform_trade t JOIN platform_db.platform_company p ON p.platform_key = t.platform_key
            SET t.cancel_status = 'REQUESTED', t.cancel_request_id = ?, t.cancel_requested_at = UTC_TIMESTAMP(3),
                t.source_revision = t.source_revision + 1
            WHERE p.platform_code = ? AND t.order_id = ?
            """, "ONE-SIDE-CANCEL-" + paid, c.platform(), c.order()));
        trades.collect();
        refunds.collectRequests();
        refunds.collectRequests();
        long refund = refundId(c);
        assertEquals("REJECTED", status(refund));
        assertEquals("REFUND_ALREADY_PAID", bank.queryForObject("""
            SELECT reason FROM bank_settlement_db.settlement_refund WHERE refund_id = ?
            """, String.class, refund));
        assertEquals(1L, bank.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.settlement_refund WHERE payment_record_id = ?
            """, Long.class, c.paymentId()));
        assertEquals(List.of("DEBIT", "CREDIT"), bank.queryForList("""
            SELECT entry_side FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id = ? ORDER BY entry_id
            """, String.class, paid));
        assertEquals(0L, bank.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_transfer WHERE payout_id = ?
            """, Long.class, unpaid));
        assertEquals(0, count("core_refund", refund));
        assertEquals(0, count("core_ledger_entry", refund));
        assertEquals(BigDecimal.ZERO, bank.queryForObject("""
            SELECT returned_amount FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, BigDecimal.class, deposit));
        System.out.printf("한쪽 지급 후 취소: %s만 지급, 취소 REJECTED, 지급 원장 2행, 반환 원장 0행%n",
            merchantOnly ? "MERCHANT" : "PLATFORM");
    }

    private BigDecimal encryptedAccountBalance(long id) {
        return bank.queryForObject("""
            SELECT balance FROM bank_core_db.core_account
            WHERE account_id = ? AND OCTET_LENGTH(account_number) > 28 AND OCTET_LENGTH(account_number_hmac) = 32
            """, BigDecimal.class, id);
    }

    private boolean encryptedFixture() {
        return "true".equals(System.getenv("WOORIDURI_ENCRYPTED_PG_IMPORT_TEST"));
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

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 테스트 대사·승인 결과를 만들고 등록된 지급 계좌 ID를 지급 지시에 연결합니다.
     */
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 실제 수집 주문·결제의 버전을 승인·대사 증거에 저장하여 정상 지급 경로를 검증합니다.
     */
    private long preparePayout(Case c, long deposit, boolean useSeededAccount) {
        // 팀 정산계의 테스트 대사·승인·지시를 준비한다. 지급 상태와 원장은 계정계가 직접 기록한다.
        long platformId = bank.queryForObject("""
            SELECT platform_id FROM bank_settlement_db.platform WHERE platform_code = ?
            """, Long.class, c.platform());
        bank.update("""
            INSERT INTO bank_settlement_db.settlement_request
                (platform_id, external_request_id, received_at, status)
            VALUES (?, ?, UTC_TIMESTAMP(3), 'COMPLETED')
            """, platformId, "MOCK-PAID-" + c.payment());
        bank.update("""
            INSERT INTO bank_settlement_db.trade_reconciliations
                (platform_order_id, pg_payment_id, trade_status, platform_pg_expected_amount, pg_approved_amount,
                 platform_pg_cancelled_amount, pg_cancelled_amount, input_snapshot, checked_at)
            VALUES (?, ?, 'MATCHED', ?, ?, 0, 0,
                JSON_OBJECT('order_revision',(SELECT source_revision FROM bank_interface_db.interface_platform_order WHERE order_record_id=?),
                            'payment_revision',(SELECT source_revision FROM bank_interface_db.interface_pg_payment WHERE payment_record_id=?)),UTC_TIMESTAMP(3))
            """, c.orderId(), c.paymentId(), c.amount(), c.amount(),c.orderId(),c.paymentId());
        // 담당자: 최종관 / 날짜: 2026-12-03
        // 7-2 명세부터 계약은 플랫폼 템플릿과 입점사를 반드시 참조한다. 지급 검증용이므로 초안 계약으로 둔다.
        bank.update("""
            INSERT INTO bank_settlement_db.industry_template
                (industry_id, version, status, recipients, fee_policy, confirm_rule, settlement_cycle,
                 custom_fields, law_refs)
            SELECT industry_id, 'REFUND-TEST', 'DRAFT', JSON_ARRAY(), JSON_OBJECT(), JSON_OBJECT(),
                   JSON_OBJECT(), JSON_OBJECT(), JSON_ARRAY()
            FROM bank_settlement_db.platform WHERE platform_id = ?
            """, platformId);
        bank.update("""
            INSERT INTO bank_settlement_db.platform_template
                (platform_id, industry_template_id, version, status, override_fields, final_fields, created_at)
            SELECT p.platform_id, t.template_id, 'REFUND-TEST', 'DRAFT', JSON_OBJECT(), JSON_OBJECT(), UTC_TIMESTAMP(3)
            FROM bank_settlement_db.platform p JOIN bank_settlement_db.industry_template t ON t.industry_id = p.industry_id
            WHERE p.platform_id = ? AND t.version = 'REFUND-TEST'
            """, platformId);
        assertEquals(1, bank.update("""
            INSERT INTO bank_settlement_db.platform_merchant_contract
                (platform_id, platform_template_id, contract_version, created_at, merchant_id, status)
            SELECT pt.platform_id, pt.platform_template_id, 'REFUND-TEST', UTC_TIMESTAMP(3), m.merchant_id, 'DRAFT'
            FROM bank_settlement_db.platform_template pt
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = ?
            JOIN bank_settlement_db.merchant m ON m.platform_id = pt.platform_id AND m.merchant_code = o.merchant_id
            WHERE pt.platform_id = ? AND pt.version = 'REFUND-TEST'
            """, c.orderId(), platformId));
        assertEquals(1, bank.update("""
            INSERT INTO bank_settlement_db.seller_settlement_items
                (trade_reconciliation_id, request_id, contract_id, merchant_id, eligibility_status, calculation_status,
                 input_snapshot, checked_at, approval_status, approval_mode, approved_at, scheduled_at,
                 scheduled_payout_date, settlement_base_amount, platform_fee_amount, seller_discount_burden_amount,
                 seller_pg_fee_burden_amount, seller_settlement_amount, platform_payout_amount, qualified_at)
            SELECT tr.trade_reconciliation_id, r.request_id, c.contract_id, m.merchant_id, 'ELIGIBLE', 'CALCULATED',
                   tr.input_snapshot, UTC_TIMESTAMP(3), 'APPROVED', 'MANUAL',
                   UTC_TIMESTAMP() - INTERVAL 2 HOUR, UTC_TIMESTAMP() - INTERVAL 1 HOUR,
                   UTC_DATE(), ?, 1000, 0, 0, ? - 1000, 1000, UTC_TIMESTAMP() - INTERVAL 3 HOUR
            FROM bank_settlement_db.trade_reconciliations tr
            JOIN bank_settlement_db.settlement_request r ON r.platform_id = ? AND r.external_request_id = ?
            JOIN bank_settlement_db.platform_merchant_contract c ON c.platform_id = r.platform_id
                 AND c.contract_version = 'REFUND-TEST'
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
            JOIN bank_settlement_db.merchant m ON m.platform_id = r.platform_id AND m.merchant_code = o.merchant_id
                 AND m.merchant_id = c.merchant_id
            WHERE tr.platform_order_id = ?
            """, c.amount(), c.amount(), platformId, "MOCK-PAID-" + c.payment(), c.orderId()));
        // 평문 구버전 환불 테스트에 쓰던 지급 계좌 준비 방식은 유지한다.
        if (!useSeededAccount) {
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
        }
        assertEquals(1, bank.update("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, created_at)
            SELECT s.seller_settlement_item_id, d.deposit_id, a.account_id, d.account_id, a.core_account_id,
                   'PLATFORM', 1000, UTC_TIMESTAMP(3) - INTERVAL 1 HOUR, 'SCHEDULED', UTC_TIMESTAMP(3)
            FROM bank_settlement_db.seller_settlement_items s
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = s.trade_reconciliation_id
            JOIN bank_settlement_db.platform p ON p.platform_id = ?
            JOIN bank_settlement_db.settlement_account a ON a.account_id = p.settlement_account_id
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

    private long sourceTradeCount() {
        // 은행 주문 테이블은 결제 이후 상태만 받으므로 결제 전(CREATED) 주문은 수집 대상이 아니다.
        return platform.queryForObject("""
            SELECT COUNT(*) FROM platform_db.platform_trade WHERE status IN ('PAID', 'COMPLETED', 'CANCELED')
            """, Long.class);
    }

    private long sourcePaymentCount() {
        return pg.queryForObject("SELECT COUNT(*) FROM pg_db.pg_transaction", Long.class);
    }
}
