/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 실제 은행 MySQL(7-2 스키마)에서 지급·예약·재시도·조회와 PG 반환을 검증합니다.
 */
/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 승인·대사 fixture의 원천 버전 증거를 보존하고 템플릿 버전을 격리해 중복 지급·반환 테스트 충돌을 막습니다.
 */
package com.woori.wooriduri.corebank;

// 담당자: 최종관 / 날짜: 2026-12-01
// 테스트용 계좌는 최종 스키마의 필수 검색값에 서로 다른 임의 바이트를 넣는다.

import java.util.List;
import java.util.UUID;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.transaction.TestTransaction;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CorePayoutValidationService;
import com.woori.wooriduri.corebank.service.CorePayoutReservationService;
import com.woori.wooriduri.corebank.service.CoreTransferService;
import com.woori.wooriduri.corebank.service.CoreRefundService;
import com.woori.wooriduri.corebank.controller.CoreRefundController;
import com.woori.wooriduri.corebank.repository.CoreRefundRepository;
import com.woori.wooriduri.corebank.dto.CoreTransferRetryRequest;
import com.woori.wooriduri.corebank.controller.CoreTransferController;
import com.woori.wooriduri.corebank.controller.CoreTransferExceptionHandler;
import com.woori.wooriduri.corebank.repository.CoreTransferRepository;

import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.service.CoreDepositService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

@SpringBootTest
@Transactional // 테스트에 추가한 가상 데이터는 테스트 종료 시 롤백된다.
class CorePayoutValidationTest {
    @Autowired CorePayoutValidationService service;
    @Autowired CoreDepositService depositService;
    @Autowired CorePayoutReservationService reservation;
    @Autowired CoreTransferService transfer;
    @Autowired CoreRefundService refund;
    @Autowired com.woori.wooriduri.corebank.repository.CorePayoutReservationRepository externalRefundLocks;
    @Autowired com.woori.wooriduri.corebank.service.CoreLedgerService ledger;
    @MockitoSpyBean CoreRefundRepository refundRepository;
    @MockitoSpyBean CoreTransferRepository transferRepository;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 미대사·재원 부족·미승인·미도래·보류·계좌 제한·중복을 차단하고 정상 지급 정보를 반환하는지 확인합니다.
     */
    @Test
    void validatesSavedInstructionsAgainstCurrentFundsAndStatus() {
        Fixture f = prepare();
        // 공용 계좌에 20만 원이 있어도 입금 대사가 끝나기 전에는 지급할 수 없다.
        assertBlocked("DEPOSIT_NOT_MATCHED", f);
        jdbc.update("UPDATE bank_core_db.core_deposit SET reconciliation_status = 'MATCHED' WHERE deposit_id = ?", f.deposit());
        // 해당 결제 5만 원 중 2만 5천 원은 이미 예약 중이라 3만 원 지급 지시를 막는다.
        assertBlocked("INSUFFICIENT_FUNDS", f);
        jdbc.update("UPDATE bank_settlement_db.settlement_payout_instruction SET status = 'SCHEDULED', reserved_amount = 0 WHERE payout_id = ?", f.otherPayout());
        jdbc.update("UPDATE bank_settlement_db.seller_settlement_items SET approval_status = 'HELD' WHERE seller_settlement_item_id = ?", f.item());
        assertBlocked("PAYOUT_NOT_APPROVED", f);
        jdbc.update("UPDATE bank_settlement_db.seller_settlement_items SET approval_status = 'APPROVED' WHERE seller_settlement_item_id = ?", f.item());
        jdbc.update("UPDATE bank_settlement_db.settlement_payout_instruction SET scheduled_at = UTC_TIMESTAMP() + INTERVAL 1 DAY WHERE payout_id = ?", f.payout());
        assertBlocked("PAYOUT_NOT_DUE", f);
        jdbc.update("UPDATE bank_settlement_db.settlement_payout_instruction SET scheduled_at = UTC_TIMESTAMP() - INTERVAL 1 HOUR WHERE payout_id = ?", f.payout());
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET hold_status = 'HELD' WHERE order_record_id = ?", f.order());
        assertBlocked("PAYMENT_BLOCKED", f);
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET hold_status = 'CLEAR' WHERE order_record_id = ?", f.order());
        jdbc.update("UPDATE bank_core_db.core_account SET status = 'FROZEN' WHERE account_id = ?", f.recipient());
        assertBlocked("ACCOUNT_NOT_PAYABLE", f);
        jdbc.update("UPDATE bank_core_db.core_account SET status = 'ACTIVE' WHERE account_id = ?", f.recipient());

        // 정상 조건에서 DB의 지시 금액과 수취 계좌를 반환하고 어떠한 재원도 쓰지 않는다.
        var result = service.validateNewPayout(f.payout());
        assertEquals("30000", result.amount().toPlainString());
        assertEquals(f.recipient(), result.toAccountId());
        assertEquals("200000", jdbc.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id = ?", String.class, result.fromAccountId()));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_transfer WHERE payout_id = ?", Integer.class, f.payout()));
        assertEquals("0", jdbc.queryForObject("SELECT reserved_amount FROM bank_core_db.core_deposit WHERE deposit_id = ?", String.class, f.deposit()));

        // 성공한 이체가 이미 있으면 같은 지시를 신규 지급으로 진행하지 않는다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_transfer
                (payout_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status, requested_at, completed_at)
            VALUES (?, ?, ?, ?, 30000, ?, 'SUCCEEDED', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
            """, f.payout(), f.deposit(), result.fromAccountId(), f.recipient(), "b".repeat(64));
        assertBlocked("TRANSFER_EXISTS", f);
    }

    @Test
    void rejectsMissingAndInvalidInstructionIds() {
        assertEquals(400, assertThrows(CoreDepositException.class, () -> service.validateNewPayout(0)).status().value());
        assertEquals(404, assertThrows(CoreDepositException.class, () -> service.validateNewPayout(Long.MAX_VALUE)).status().value());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 미대사 지시는 막고 같은 지시의 재요청은 예약액을 다시 더하지 않는지 확인합니다.
     */
    @Test
    void reservesApprovedFundsOnlyOnce() {
        Fixture f = prepare();
        assertEquals("DEPOSIT_NOT_MATCHED",
            assertThrows(CoreDepositException.class, () -> reservation.reserve(f.payout())).code());
        assertReservationTotals(f, "0");

        // 대사 완료 후 이전 25,000원 예약을 해제한 상태를 준비한다.
        makeReady(f);
        var first = reservation.reserve(f.payout());
        assertEquals("30000", first.amount().toPlainString());
        assertEquals(first, reservation.reserve(f.payout()));
        assertReservationTotals(f, "30000");
        assertEquals("RESERVED", jdbc.queryForObject("""
            SELECT status FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
            """, String.class, f.payout()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약 후 트랜잭션이 실패하면 지시·입금·계좌가 모두 이전 값으로 돌아오는지 확인합니다.
     */
    @Test
    void rollsBackAllReservationWritesOnFailure() {
        Fixture f = prepare();
        makeReady(f);
        commitFixtures();
        try {
            // 실제 서비스 호출은 바깥 트랜잭션에 참여한다. 기록을 본 뒤 일부러 실패시킨다.
            var tx = new TransactionTemplate(transactionManager);
            assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
                reservation.reserve(f.payout());
                assertReservationTotals(f, "30000");
                throw new IllegalStateException("테스트용 실패");
            }));
            assertReservationTotals(f, "0");
            assertEquals("SCHEDULED", jdbc.queryForObject("""
                SELECT status FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
                """, String.class, f.payout()));
        } finally {
            cleanCommittedFixture(f);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 두 스레드가 같은 결제의 돈을 동시에 예약할 때 후속 요청이 커밋된 잔액을 다시 보도록 검증합니다.
     */
    @Test
    void rejectsOverbookedApprovalBeforeReservation() {
        Fixture f = prepare();
        makeReady(f);

        // 서로 다른 수취인에게 3만 원씩 승인된 테스트 지시를 만든다.
        // 같은 결제에는 5만 원만 배정돼 있으므로 독립적으로는 가능해도 둘 다 예약할 수 없다.
        long merchantCore = addAccount("SIM-" + UUID.randomUUID(), "MERCHANT", 0);
        long merchantAccount = insert("""
            INSERT INTO bank_settlement_db.settlement_account
                (owner_type, bank_code, bank_name, account_number, account_holder, is_verified,
                 status, created_at, merchant_id, core_account_id)
            VALUES ('MERCHANT', 'TEST', '모의 은행', 'TEST', '테스트', 1, 'ACTIVE', UTC_TIMESTAMP(3), ?, ?)
            """, f.merchant(), merchantCore);
        jdbc.update("UPDATE bank_settlement_db.merchant SET settlement_account_id = ? WHERE merchant_id = ?", merchantAccount, f.merchant());
        jdbc.update("""
            UPDATE bank_settlement_db.seller_settlement_items
            SET settlement_base_amount = 60000, seller_settlement_amount = 30000
            WHERE seller_settlement_item_id = ?
            """, f.item());
        jdbc.update("""
            UPDATE bank_settlement_db.settlement_payout_instruction
            SET amount = 30000, settlement_account_id = ?, to_account_id = ?
            WHERE payout_id = ?
            """, merchantAccount, merchantCore, f.otherPayout());
        // 입금 전체 한도는 여유 있게 둬서 두 번째 지시가 결제별 한도 때문에 차단되는지 확인한다.
        jdbc.update("UPDATE bank_core_db.core_deposit SET amount = 100000 WHERE deposit_id = ?", f.deposit());
        jdbc.update("""
            UPDATE bank_settlement_db.pg_deposit_reconciliations
            SET statement_pg_payout_amount = 100000, verified_bank_deposit_amount = 100000, core_posted_amount = 100000
            WHERE deposit_id = ?
            """, f.deposit());
        jdbc.update("""
            UPDATE bank_interface_db.interface_pg_batch SET declared_amount = 100000, declared_count = 2 WHERE batch_record_id = ?
            """, f.batch());
        jdbc.update("""
            INSERT INTO bank_interface_db.interface_pg_batch_item (batch_record_id, payment_id, statement_amount, statement_fee)
            VALUES (?, 'TEST-OTHER-PAYMENT', 50000, 0)
            """, f.batch());

        // 담당자: 김다윤 / 날짜: 2026-12-04
        // 기능: 원천 결제 5만원을 넘도록 승인 금액을 변조한 지시는 예약 경쟁 전에 차단합니다.
        assertBlocked("PAYMENT_BLOCKED", f);
        var error=assertThrows(CoreDepositException.class,()->service.validateNewPayout(f.otherPayout()));
        assertEquals("PAYMENT_BLOCKED",error.code());
        assertReservationTotals(f,"0");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 API 입력·권한·재전송 계약과 두 계좌·원장의 실제 변경을 검증합니다.
     */
    @Test
    void transferApiPostsAndReturnsTheSameResultOnReplay() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String body = "{\"payout_id\":\"" + f.payout() + "\"}";
        mvc.perform(post("/api/core/transfers").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/core/transfers").contentType(MediaType.APPLICATION_JSON).content(body)
                .principal(() -> "test-operator"))
            .andExpect(status().isForbidden());
        mvc.perform(transferRequest(null, body)).andExpect(status().isBadRequest());
        mvc.perform(transferRequest("bad-id", "{\"payout_id\":123}")).andExpect(status().isBadRequest());
        mvc.perform(transferRequest("bad-field", "{\"payout_id\":\"123\",\"amount\":\"1\"}"))
            .andExpect(status().isBadRequest());

        // SCHEDULED에서 시작해 이 요청 안에서 필요한 금액을 예약하고 지급까지 확정한다.
        String result = mvc.perform(transferRequest("pay-once", body)).andExpect(status().isOk())
            .andExpect(jsonPath("$.payout_id").value(Long.toString(f.payout())))
            .andExpect(jsonPath("$.amount").value("30000"))
            .andExpect(jsonPath("$.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.attempt_count").value(1))
            .andExpect(jsonPath("$.failure_reason").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.completed_at").value(org.hamcrest.Matchers.endsWith("Z")))
            .andExpect(jsonPath("$.length()").value(11))
            .andReturn().getResponse().getContentAsString();
        assertEquals(result, mvc.perform(transferRequest("pay-once", body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(result, mvc.perform(transferRequest("another-key", body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(transferRequest("pay-once", "{\"payout_id\":\"" + f.otherPayout() + "\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertCompletedTransfer(f);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 두 번째 지급 원장 쓰기가 실패하면 기존 예약은 남고 이번 지급만 모두 롤백되는지 검사합니다.
     */
    @Test
    void rollsBackFailedLedgerAndKeepsPreviouslyCommittedReservation() {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        commitFixtures();
        try {
            // 첫 원장과 두 계좌 변경이 실제로 들어간 뒤 두 번째 원장에서만 DB 오류를 재현한다.
            doAnswer(invocation -> {
                assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id = ?
                    """, Integer.class, f.payout()));
                assertEquals("170000", jdbc.queryForObject("""
                    SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
                    """, String.class, f.fund()));
                throw new DataAccessResourceFailureException("테스트용 두 번째 원장 실패");
            }).when(transferRepository).insertLedger(eq(f.payout()), eq(f.recipient()), eq("CREDIT"),
                any(BigDecimal.class), any(LocalDateTime.class));
            assertThrows(DataAccessResourceFailureException.class,
                () -> transfer.execute("test-settlement", "forced-failure", Long.toString(f.payout())));
            assertReservationTotals(f, "30000");
            assertEquals("RESERVED", jdbc.queryForObject("""
                SELECT status FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
                """, String.class, f.payout()));
            assertEquals("0", jdbc.queryForObject("""
                SELECT paid_amount FROM bank_core_db.core_deposit WHERE deposit_id = ?
                """, String.class, f.deposit()));
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_core_db.core_transfer_request WHERE payout_id = ?
                """, Integer.class, f.payout()));
        } finally {
            cleanCommittedFixture(f);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 서로 다른 DB 연결에서 같은 지급 지시를 동시에 실행해도 한 건만 반영되는지 확인합니다.
     */
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지급 지시별 요청 키를 사용해 이전 테스트 실행과의 충돌 없이 중복 방지를 검증합니다.
     */
    @Test
    void concurrentTransfersPayAnInstructionOnlyOnce() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        commitFixtures();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                await(start);
                return transfer.execute("test-settlement", "concurrent-a-"+f.payout(), Long.toString(f.payout()));
            });
            var second = executor.submit(() -> {
                await(start);
                return transfer.execute("test-settlement", "concurrent-b-"+f.payout(), Long.toString(f.payout()));
            });
            start.countDown();
            assertEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertCompletedTransfer(f);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
            cleanCommittedFixture(f);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약 후 주문이 보류되면 출금·수취·원장 변경 없이 지급을 차단합니다.
     */
    @Test
    void blocksTransferWhenOrderWasHeldAfterReservation() {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET hold_status = 'HELD' WHERE order_record_id = ?", f.order());

        assertEquals("PAYMENT_BLOCKED", assertThrows(CoreDepositException.class,
            () -> transfer.execute("test-settlement", "held-order", Long.toString(f.payout()))).code());
        assertReservationTotals(f, "30000");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 동일 정산 주체가 지급 지시 ID로 자신의 결과만 읽고 DB 기록을 바꾸지 않는지 확인합니다.
     */
    @Test
    void readsTransferByInstructionOnlyForItsAuthenticatedRequester() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String path = "/api/core/transfers/by-instruction";
        String id = Long.toString(f.payout());

        mvc.perform(get(path).param("payout_id", id)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).param("payout_id", id).principal(() -> "test-operator"))
            .andExpect(status().isForbidden());
        mvc.perform(settlementLookup("test-settlement")).andExpect(status().isBadRequest());
        for (String invalid : List.of("", "abc", "0", "-1", "9223372036854775808")) {
            mvc.perform(settlementLookup("test-settlement").param("payout_id", invalid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        // 승인된 지시가 있어도 이체 결과가 아직 없으면 404다.
        mvc.perform(settlementLookup("test-settlement").param("payout_id", id))
            .andExpect(status().isNotFound());

        String body = "{\"payout_id\":\"" + id + "\"}";
        String executed = mvc.perform(transferRequest("lost-response", body)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        // 요청 키를 보내지 않고도 실행 응답과 같은 결과를 얻는다.
        String read = mvc.perform(settlementLookup("test-settlement").param("payout_id", id))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(executed, read);
        String missing = mvc.perform(settlementLookup("test-settlement")
                .param("payout_id", Long.toString(f.otherPayout())))
            .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String hidden = mvc.perform(settlementLookup("other-settlement").param("payout_id", id))
            .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertEquals(missing, hidden);
        assertCompletedTransfer(f);
        assertEquals(1, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_transfer_request WHERE payout_id = ?
            """, Integer.class, f.payout()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 저장된 처리 대기·실패 결과를 그대로 표시하고 조회가 새 지급을 실행하지 않는지 확인합니다.
     */
    @Test
    void readsPendingAndFailedRecordsWithoutExecutingPayment() throws Exception {
        Fixture f = prepare();
        jdbc.update("""
            INSERT INTO bank_core_db.core_transfer
                (payout_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status,
                 attempt_count, requested_at)
            VALUES (?, ?, ?, ?, 30000, ?, 'PENDING', 1, '2026-11-29 01:02:03.456')
            """, f.payout(), f.deposit(), f.fund(), f.recipient(), "a".repeat(64));
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String id = Long.toString(f.payout());

        // 결과 행만 있고 요청자 범위를 증명하는 기록이 없는 기존 데이터는 내부 조회에서 숨긴다.
        mvc.perform(settlementLookup("test-settlement").param("payout_id", id))
            .andExpect(status().isNotFound());

        // 조회 검증용으로 현재 주체가 이 지시를 요청했다는 기록을 만든다.
        // 현재 지급 실행은 성공 기록을 커밋하므로 PENDING·FAILED는 의미 있는 DB 행으로 직접 준비한다.
        transferRepository.lockRequest(sha256Field("test-settlement"), sha256Field("fixture"),
            f.payout(), null, LocalDateTime.of(2026, 11, 29, 1, 2, 3));
        mvc.perform(settlementLookup("test-settlement").param("payout_id", id))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.requested_at").value("2026-11-29T01:02:03.456Z"))
            .andExpect(jsonPath("$.completed_at").value(org.hamcrest.Matchers.nullValue()));
        jdbc.update("""
            UPDATE bank_core_db.core_transfer SET status = 'FAILED', failure_reason = '테스트 실패'
            WHERE payout_id = ?
            """, f.payout());
        mvc.perform(settlementLookup("test-settlement").param("payout_id", id))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.failure_reason").value("테스트 실패"))
            .andExpect(jsonPath("$.attempt_count").value(1));
        assertEquals("200000:0", jdbc.queryForObject("""
            SELECT CONCAT(balance, ':', held_balance) FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id = ?
            """, Integer.class, f.payout()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 은행 운영자가 기존 이체 한 건을 읽고 다른 역할의 접근은 차단되는지 검사합니다.
     */
    @Test
    void operatorReadsTransferDetailsById() throws Exception {
        Fixture f = prepare();
        seedTransferForLookup(f.payout(), "FAILED", "2026-11-29 02:00:00.123");
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String path = "/api/core/transfers/{id}";
        String id = Long.toString(f.payout());

        // 운영자는 요청 키가 없는 과거 기록도 상세 조회할 수 있다.
        mvc.perform(operatorTransfer(get(path, id))).andExpect(status().isOk())
            .andExpect(jsonPath("$.payout_id").value(id))
            .andExpect(jsonPath("$.deposit_id").value(Long.toString(f.deposit())))
            .andExpect(jsonPath("$.from_account_id").value(Long.toString(f.fund())))
            .andExpect(jsonPath("$.to_account_id").value(Long.toString(f.recipient())))
            .andExpect(jsonPath("$.amount").value("30000"))
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.failure_reason").value("테스트 실패"))
            .andExpect(jsonPath("$.completed_at").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get(path, id)).andExpect(status().isUnauthorized());
        mvc.perform(get(path, id).with(mock -> {
            mock.setUserPrincipal(() -> "test-settlement");
            mock.addUserRole("SETTLEMENT_INTERNAL");
            return mock;
        })).andExpect(status().isForbidden());
        mvc.perform(operatorTransfer(get(path, "9223372036854775808"))).andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(path, Long.toString(f.otherPayout())))).andExpect(status().isNotFound());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 목록의 조건 조합, 시간 경계, 정렬, 페이지, 전체 건수를 실제 DB에서 검사합니다.
     */
    @Test
    void operatorFiltersAndPagesTransferHistory() throws Exception {
        Fixture left = prepare();
        Fixture right = prepare();
        String pgId = "TEST-PG-" + UUID.randomUUID();
        jdbc.update("UPDATE bank_core_db.core_deposit SET pg_id = ? WHERE deposit_id IN (?, ?)", pgId, left.deposit(), right.deposit());
        // 같은 밀리초의 지급 두 개와 범위 바깥의 두 개를 준비한다.
        seedTransferForLookup(left.payout(), "SUCCEEDED", "2026-11-29 02:00:00.123");
        seedTransferForLookup(left.otherPayout(), "FAILED", "2026-11-29 02:00:00.123");
        seedTransferForLookup(right.payout(), "PENDING", "2026-11-29 02:00:00.124");
        seedTransferForLookup(right.otherPayout(), "SUCCEEDED", "2026-11-29 02:00:00.122");
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String path = "/api/core/transfers";

        mvc.perform(operatorTransfer(get(path)).param("pg_id", pgId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20))
            .andExpect(jsonPath("$.total").value(4))
            .andExpect(jsonPath("$.items[0].payout_id").value(Long.toString(right.payout())));
        for (int page = 0; page < 3; page++) {
            var result = mvc.perform(operatorTransfer(get(path)).param("pg_id", pgId)
                    .param("from", "2026-11-29T02:00:00.123Z").param("to", "2026-11-29T02:00:00.124Z")
                    .param("page", Integer.toString(page)).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(page)).andExpect(jsonPath("$.size").value(1));
            if (page == 2) {
                result.andExpect(jsonPath("$.items.length()").value(0));
            } else {
                long expected = page == 0 ? left.otherPayout() : left.payout();
                result.andExpect(jsonPath("$.items[0].payout_id").value(Long.toString(expected)));
            }
        }
        mvc.perform(operatorTransfer(get(path)).param("pg_id", pgId)
                .param("deposit_id", Long.toString(left.deposit())).param("status", "SUCCEEDED")
                .param("from", "2026-11-29T02:00:00.1229Z").param("to", "2026-11-29T02:00:00.1239Z"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].payout_id").value(Long.toString(left.payout())));
        mvc.perform(operatorTransfer(get(path)).param("pg_id", pgId)
                .param("deposit_id", Long.toString(right.deposit())).param("status", "FAILED"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0))
            .andExpect(jsonPath("$.items.length()").value(0));
        // 큰 페이지 번호에서 오프셋이 음수로 넘치지 않아야 한다.
        mvc.perform(operatorTransfer(get(path)).param("pg_id", pgId)
                .param("page", "2147483647").param("size", "100"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(4))
            .andExpect(jsonPath("$.items.length()").value(0));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 목록의 운영자 권한과 잘못된 검색 조건을 검사합니다.
     */
    @Test
    void operatorTransferListValidatesAccessAndParameters() throws Exception {
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String path = "/api/core/transfers";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).principal(() -> "ordinary-user")).andExpect(status().isForbidden());
        for (String[] input : new String[][] {
            {"page", "-1"}, {"page", "2147483648"}, {"size", "0"}, {"size", "101"}, {"size", ""},
            {"status", "UNKNOWN"}, {"deposit_id", "0"}, {"deposit_id", "x"},
            {"pg_id", " "}, {"pg_id", "x".repeat(65)}, {"from", "2026-11-29"},
            {"to", "2026-11-29T09:00:00+09:00"}
        }) {
            mvc.perform(operatorTransfer(get(path)).param(input[0], input[1]))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        mvc.perform(operatorTransfer(get(path)).param("from", "2026-11-30T00:00:00Z")
                .param("to", "2026-11-29T00:00:00Z"))
            .andExpect(status().isBadRequest());
    }

    // 실제 사용자 인증을 바꾸지 않고 테스트 요청에만 은행 운영자 역할을 설정한다.
    private MockHttpServletRequestBuilder operatorTransfer(MockHttpServletRequestBuilder request) {
        return request.with(mock -> {
            mock.setUserPrincipal(() -> "test-operator");
            mock.addUserRole("BANK_OPERATOR");
            return mock;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 상태·기간·정렬을 조회할 수 있도록 테스트용 이체 결과를 준비합니다.
     */
    private void seedTransferForLookup(long payoutId, String status, String requestedAt) {
        String completedAt = "SUCCEEDED".equals(status) ? requestedAt : null;
        String failureReason = "FAILED".equals(status) ? "테스트 실패" : null;
        // 조회 테스트이므로 돈을 이동시키지 않고 실제 MySQL 결과 행만 준비한다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_transfer
                (payout_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status, attempt_count,
                 failure_reason, requested_at, completed_at)
            SELECT payout_id, deposit_id, from_account_id, to_account_id, amount, ?, ?, 1, ?, ?, ?
            FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
            """, "a".repeat(64), status, failureReason, requestedAt, completedAt, payoutId);
    }

    // 테스트에만 사용자와 정산계 역할을 부여한다. 서버의 실제 인증을 우회하지 않는다.
    private MockHttpServletRequestBuilder settlementLookup(String actor) {
        return get("/api/core/transfers/by-instruction").with(mock -> {
            mock.setUserPrincipal(() -> actor);
            mock.addUserRole("SETTLEMENT_INTERNAL");
            return mock;
        });
    }

    // 요청 기록 준비용. 실제 저장 규칙대로 문자열 바이트 길이를 앞에 붙여 해시한다.
    private String sha256Field(String value) throws java.security.NoSuchAlgorithmException {
        byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var data = java.nio.ByteBuffer.allocate(Integer.BYTES + bytes.length);
        data.putInt(bytes.length).put(bytes);
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data.array()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 재시도 성공, 같은 키 반복, 사유 충돌, 실행 키 재사용 차단을 API로 검증합니다.
     */
    @Test
    void retriesFailedPayoutOnceAndChecksTheRequestPayload() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        seedTransferForLookup(f.payout(), "FAILED", "2026-11-29 02:00:00.123");
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();

        // 아직 FAILED라도 요청자가 확인한 상태가 다르면 먼저 다시 조회해야 한다.
        mvc.perform(retryRequest(f.payout(), "stale", "PENDING", "원인 확인"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRANSFER_STATUS_CHANGED"));
        var response = mvc.perform(retryRequest(f.payout(), "retry-once", "FAILED", "동결 해제 확인"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.requested_at").value("2026-11-29T02:00:00.123Z"))
            .andExpect(jsonPath("$.payload_hash").value("a".repeat(64)))
            .andExpect(jsonPath("$.failure_reason").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.attempt_count").value(2))
            .andReturn().getResponse().getContentAsString();
        assertEquals(response, mvc.perform(retryRequest(f.payout(), "retry-once", "FAILED", "동결 해제 확인"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(response, mvc.perform(retryRequest(f.payout(), "already-paid", "SUCCEEDED", "지급 확인"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(retryRequest(f.payout(), "retry-once", "FAILED", "다른 사유"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        mvc.perform(transferRequest("retry-once", "{\"payout_id\":\"" + f.payout() + "\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertCompletedTransfer(f, 2);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 재시도 권한과 필수 입력, PENDING 및 결과 없음의 차단을 확인합니다.
     */
    @Test
    void retryDoesNotRunPendingOrMissingTransfers() throws Exception {
        Fixture f = prepare();
        seedTransferForLookup(f.payout(), "PENDING", "2026-11-29 02:00:00.123");
        var mvc = standaloneSetup(new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String body = "{\"reason\":\"상태 확인\",\"expected_status\":\"PENDING\"}";
        mvc.perform(post("/api/core/transfers/{id}/retry", f.payout()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/core/transfers/{id}/retry", f.payout()).contentType(MediaType.APPLICATION_JSON).content(body)
                .principal(() -> "test-operator"))
            .andExpect(status().isForbidden());
        mvc.perform(retryRequest(f.payout(), null, "PENDING", "상태 확인")).andExpect(status().isBadRequest());
        mvc.perform(retryRequest(f.payout(), "blank", "PENDING", " ")).andExpect(status().isBadRequest());
        mvc.perform(retryRequest(f.payout(), "unknown", "UNKNOWN", "상태 확인")).andExpect(status().isBadRequest());
        mvc.perform(retryRequest(f.payout(), "pending", "PENDING", "상태 확인"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRANSFER_PENDING"));
        mvc.perform(retryRequest(f.otherPayout(), "missing", "FAILED", "상태 확인")).andExpect(status().isNotFound());
        assertEquals("PENDING:1", jdbc.queryForObject("""
            SELECT CONCAT(status, ':', attempt_count) FROM bank_core_db.core_transfer WHERE payout_id = ?
            """, String.class, f.payout()));
        assertEquals("200000", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 실패 당시 값이 다르거나 지급 원장이 남았거나 현재 주문이 보류된 경우 재시도를 차단합니다.
     */
    @Test
    void retryRechecksOriginalTransferAndCurrentConditions() {
        Fixture f = prepare();
        makeReady(f);
        seedTransferForLookup(f.payout(), "FAILED", "2026-11-29 02:00:00.123");
        var retryBody = new CoreTransferRetryRequest("실패 원인 확인", "FAILED");
        String id = Long.toString(f.payout());
        jdbc.update("UPDATE bank_core_db.core_transfer SET amount = 31000 WHERE payout_id = ?", f.payout());
        assertEquals("ORIGINAL_TRANSFER_CONFLICT", assertThrows(CoreDepositException.class,
            () -> transfer.retry("test-settlement", "changed-amount", id, retryBody)).code());
        jdbc.update("UPDATE bank_core_db.core_transfer SET amount = 30000 WHERE payout_id = ?", f.payout());
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET hold_status = 'HELD' WHERE order_record_id = ?", f.order());
        assertEquals("PAYMENT_BLOCKED", assertThrows(CoreDepositException.class,
            () -> transfer.retry("test-settlement", "held-order-retry", id, retryBody)).code());
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET hold_status = 'CLEAR' WHERE order_record_id = ?", f.order());
        // FAILED라고 표시됐어도 기존 지급 원장이 발견되면 운영자가 조사해야 한다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_ledger_entry
                (transfer_payout_id, account_id, entry_side, amount, balance_after, occurred_at)
            VALUES (?, ?, 'DEBIT', 30000, 170000, UTC_TIMESTAMP(3))
            """, f.payout(), f.fund());
        assertEquals("ORIGINAL_TRANSFER_CONFLICT", assertThrows(CoreDepositException.class,
            () -> transfer.retry("test-settlement", "ledger-already-exists", id, retryBody)).code());
        assertEquals("FAILED:1", jdbc.queryForObject("""
            SELECT CONCAT(status, ':', attempt_count) FROM bank_core_db.core_transfer WHERE payout_id = ?
            """, String.class, f.payout()));
        assertEquals("200000", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 재시도 원장 오류가 실패 이력과 기존 예약을 되돌리고 같은 키로 다시 실행할 수 있는지 검사합니다.
     */
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지급 지시별 요청 키를 사용해 이전 테스트 실행과의 충돌 없이 중복 방지를 검증합니다.
     */
    @Test
    void rollsBackRetryAndPreservesThePreviousFailedResult() {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        seedTransferForLookup(f.payout(), "FAILED", "2026-11-29 02:00:00.123");
        commitFixtures();
        try {
            var failOnce = new java.util.concurrent.atomic.AtomicBoolean(true);
            doAnswer(invocation -> {
                if (failOnce.getAndSet(false)) {
                    // 실패 지점에서 상태와 차수는 바뀌었지만 트랜잭션 밖에는 아직 보이지 않는다.
                    assertEquals("SUCCEEDED:2", jdbc.queryForObject("""
                        SELECT CONCAT(status, ':', attempt_count) FROM bank_core_db.core_transfer WHERE payout_id = ?
                        """, String.class, f.payout()));
                    throw new DataAccessResourceFailureException("테스트용 두 번째 원장 오류");
                }
                return invocation.callRealMethod();
            }).when(transferRepository).insertLedger(eq(f.payout()), eq(f.recipient()), eq("CREDIT"),
                any(BigDecimal.class), any(LocalDateTime.class));
            var reason = new CoreTransferRetryRequest("원인 확인", "FAILED");
            String id = Long.toString(f.payout());
            assertThrows(DataAccessResourceFailureException.class,
                () -> transfer.retry("test-settlement", "retry-after-rollback-"+f.payout(), id, reason));
            assertEquals("FAILED:1:테스트 실패", jdbc.queryForObject("""
                SELECT CONCAT(status, ':', attempt_count, ':', failure_reason)
                FROM bank_core_db.core_transfer WHERE payout_id = ?
                """, String.class, f.payout()));
            assertEquals("RESERVED:30000", jdbc.queryForObject("""
                SELECT CONCAT(status, ':', reserved_amount)
                FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
                """, String.class, f.payout()));
            assertEquals("200000:30000", jdbc.queryForObject("""
                SELECT CONCAT(balance, ':', held_balance) FROM bank_core_db.core_account WHERE account_id = ?
                """, String.class, f.fund()));
            assertEquals("30000:0", jdbc.queryForObject("""
                SELECT CONCAT(reserved_amount, ':', paid_amount) FROM bank_core_db.core_deposit WHERE deposit_id = ?
                """, String.class, f.deposit()));
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id = ?
                """, Integer.class, f.payout()));
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_core_db.core_transfer_request WHERE payout_id = ?
                """, Integer.class, f.payout()));
            assertEquals(2, transfer.retry("test-settlement", "retry-after-rollback-"+f.payout(), id, reason).attemptCount());
            assertCompletedTransfer(f, 2);
        } finally {
            cleanCommittedFixture(f);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 두 개의 DB 연결에서 동시 재시도를 해도 차수가 한 번만 증가하고 돈도 한 번만 이동하는지 검사합니다.
     */
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지급 지시별 요청 키를 사용해 이전 테스트 실행과의 충돌 없이 중복 방지를 검증합니다.
     */
    @Test
    void concurrentRetryIncrementsAttemptOnlyOnce() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        seedTransferForLookup(f.payout(), "FAILED", "2026-11-29 02:00:00.123");
        commitFixtures();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var body = new CoreTransferRetryRequest("원인 해결 확인", "FAILED");
            String id = Long.toString(f.payout());
            var first = executor.submit(() -> {
                await(start);
                return transfer.retry("test-settlement", "retry-a-"+f.payout(), id, body);
            });
            var second = executor.submit(() -> {
                await(start);
                return transfer.retry("test-settlement", "retry-b-"+f.payout(), id, body);
            });
            start.countDown();
            assertEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertCompletedTransfer(f, 2);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
            cleanCommittedFixture(f);
        }
    }

    // 테스트에서만 요청에 정산계 내부 권한을 설정한다.
    private MockHttpServletRequestBuilder retryRequest(long payoutId, String key, String expected, String reason) {
        var request = post("/api/core/transfers/{id}/retry", payoutId).contentType(MediaType.APPLICATION_JSON)
            .content("{\"reason\":\"" + reason + "\",\"expected_status\":\"" + expected + "\"}")
            .with(mock -> {
                mock.setUserPrincipal(() -> "test-settlement");
                mock.addUserRole("SETTLEMENT_INTERNAL");
                return mock;
            });
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 API 권한, 전액 반환, 해당 주문의 예약 해제와 중복 방지를 확인합니다.
     */
    @Test
    void returnsFullPaymentAndOnlyReleasesReservationsForItsOrder() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        var r = prepareRefund(f);
        var mvc = standaloneSetup(new CoreRefundController(refund), new CoreTransferController(transfer))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String body = "{\"refund_id\":\"" + r.id() + "\"}";
        mvc.perform(post("/api/core/refunds").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/core/refunds").contentType(MediaType.APPLICATION_JSON).content(body)
                .principal(() -> "operator"))
            .andExpect(status().isForbidden());
        mvc.perform(refundRequest(null, body)).andExpect(status().isBadRequest());
        mvc.perform(refundRequest("bad-id", "{\"refund_id\":3}")).andExpect(status().isBadRequest());
        mvc.perform(refundRequest("bad-amount", "{\"refund_id\":\"3\",\"amount\":\"100\"}"))
            .andExpect(status().isBadRequest());

        // 다른 합산 입금에서 같은 공용 계좌를 쓰는 1만 원 예약을 둔다.
        Fixture other = prepare();
        jdbc.update("""
            UPDATE bank_core_db.core_deposit SET account_id = ?, reserved_amount = 10000 WHERE deposit_id = ?
            """, f.fund(), other.deposit());
        jdbc.update("""
            UPDATE bank_settlement_db.settlement_payout_instruction
            SET from_account_id = ?, amount = 10000, reserved_amount = 10000
            WHERE payout_id = ?
            """, f.fund(), other.otherPayout());
        jdbc.update("UPDATE bank_core_db.core_account SET held_balance = held_balance + 10000 WHERE account_id = ?", f.fund());

        String result = mvc.perform(refundRequest("refund-once", body)).andExpect(status().isOk())
            .andExpect(jsonPath("$.refund_id").value(Long.toString(r.id())))
            .andExpect(jsonPath("$.amount").value("50000"))
            .andExpect(jsonPath("$.payment_record_id").value(Long.toString(f.payment())))
            .andExpect(jsonPath("$.status").value("SUCCEEDED")).andExpect(jsonPath("$.attempt_count").value(1))
            .andExpect(jsonPath("$.length()").value(12)).andReturn().getResponse().getContentAsString();
        assertEquals(result, mvc.perform(refundRequest("refund-once", body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(result, mvc.perform(refundRequest("another-refund-key", body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(refundRequest("refund-once", "{\"refund_id\":\"" + (r.id() + 1) + "\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        assertReturned(f, r, "10000");
        assertEquals("RESERVED:10000", jdbc.queryForObject("""
            SELECT CONCAT(status, ':', reserved_amount)
            FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
            """, String.class, other.otherPayout()));
        assertEquals("10000", jdbc.queryForObject("""
            SELECT reserved_amount FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, String.class, other.deposit()));
        mvc.perform(transferRequest("payout-after-refund", "{\"payout_id\":\"" + f.payout() + "\"}"))
            .andExpect(status().isUnprocessableContent());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 지급이 한 수취인에게라도 성공했거나 결과 미확정이면 전액 반환을 차단합니다.
     */
    @Test
    void blocksRefundAfterPartialPayoutAndDuringPendingTransfer() {
        Fixture paid = prepare();
        makeReady(paid);
        transfer.execute("test-settlement", "pay-before-refund", Long.toString(paid.payout()));
        var paidRefund = prepareRefund(paid);
        assertRefundBlocked("REFUND_ALREADY_PAID", paidRefund, "paid");
        assertCompletedTransfer(paid);

        Fixture pending = prepare();
        makeReady(pending);
        reservation.reserve(pending.payout());
        seedTransferForLookup(pending.payout(), "PENDING", "2026-11-30 01:00:00.000");
        var pendingRefund = prepareRefund(pending);
        assertRefundBlocked("PAYOUT_PENDING", pendingRefund, "pending");
        assertEquals("RESERVED:30000", jdbc.queryForObject("""
            SELECT CONCAT(status, ':', reserved_amount) FROM bank_settlement_db.settlement_payout_instruction
            WHERE payout_id = ?
            """, String.class, pending.payout()));
        assertEquals(0, countRefunds(pendingRefund));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 승인 누락, 부분 반환 및 PG 반환 계좌가 모호한 경우를 차단합니다.
     */
    @Test
    void requiresApprovalFullAmountAndUniquePgReturnAccount() {
        Fixture f = prepare();
        makeReady(f);
        var r = prepareRefund(f);
        jdbc.update("UPDATE bank_settlement_db.settlement_refund SET status = 'HELD' WHERE refund_id = ?", r.id());
        assertRefundBlocked("REFUND_NOT_APPROVED", r, "held");
        jdbc.update("UPDATE bank_settlement_db.settlement_refund SET status = 'APPROVED', amount = 49999 WHERE refund_id = ?", r.id());
        assertRefundBlocked("REFUND_AMOUNT_MISMATCH", r, "partial");
        jdbc.update("UPDATE bank_settlement_db.settlement_refund SET amount = 50000 WHERE refund_id = ?", r.id());
        jdbc.update("UPDATE bank_core_db.core_account SET status = 'FROZEN' WHERE account_id = ?", r.recipient());
        assertRefundBlocked("PG_RETURN_ACCOUNT_UNAVAILABLE", r, "frozen");
        jdbc.update("UPDATE bank_core_db.core_account SET status = 'ACTIVE' WHERE account_id = ?", r.recipient());
        long duplicate = addAccount("SIM-" + UUID.randomUUID(), "PG_RETURN", 0);
        jdbc.update("UPDATE bank_core_db.core_account SET owner_ref = ? WHERE account_id = ?", r.pgId(), duplicate);
        assertRefundBlocked("PG_RETURN_ACCOUNT_UNAVAILABLE", r, "ambiguous");
        assertEquals(0, countRefunds(r));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 두 번째 원장의 실패로 반환과 예약 해제가 함께 롤백되는지 확인합니다.
     */
    @Test
    void rollsBackRefundAndPayoutCancellationOnLedgerFailure() {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        var r = prepareRefund(f);
        commitFixtures();
        try {
            // 첫 번째 원장까지 기록된 상태에서 두 번째 원장 쓰기만 실패시킨다.
            doAnswer(invocation -> {
                assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE refund_id = ?
                    """, Integer.class, r.id()));
                assertEquals("BANK_RETURNED", jdbc.queryForObject("""
                    SELECT status FROM bank_settlement_db.settlement_refund WHERE refund_id = ?
                    """, String.class, r.id()));
                throw new DataAccessResourceFailureException("테스트용 반환 원장 실패");
            }).when(refundRepository).insertLedger(eq(r.id()), eq(r.recipient()), eq("CREDIT"),
                any(BigDecimal.class), any(LocalDateTime.class));
            assertThrows(DataAccessResourceFailureException.class,
                () -> refund.execute("test-settlement", "rollback-refund", Long.toString(r.id())));
            assertReservationTotals(f, "30000");
            assertEquals("APPROVED", jdbc.queryForObject("""
                SELECT status FROM bank_settlement_db.settlement_refund WHERE refund_id = ?
                """, String.class, r.id()));
            assertEquals("0", jdbc.queryForObject("""
                SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
                """, String.class, r.recipient()));
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_core_db.core_refund_request WHERE refund_id = ?
                """, Integer.class, r.id()));
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE refund_id = ?
                """, Integer.class, r.id()));
            assertEquals(0, countRefunds(r));
        } finally {
            cleanRefundFixture(f, r);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 트랜잭션과 지급 요청이 겹쳐도 같은 주문에서 두 작업이 모두 성공하지 않음을 확인합니다.
     */
    @Test
    void payoutWaitsForRefundOnTheSameOrderAndIsBlocked() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        var r = prepareRefund(f);
        commitFixtures();
        var refundWrote = new CountDownLatch(1);
        var releaseCommit = new CountDownLatch(1);
        var paymentStarted = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var tx = new TransactionTemplate(transactionManager);
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            var refundFuture = executor.submit(() -> tx.execute(status -> {
                var response = refund.execute("test-settlement", "refund-race", Long.toString(r.id()));
                refundWrote.countDown();
                await(releaseCommit);
                return response;
            }));
            assertTrue(refundWrote.await(5, TimeUnit.SECONDS));
            var payoutFuture = executor.submit(() -> {
                paymentStarted.countDown();
                return assertThrows(CoreDepositException.class,
                    () -> transfer.execute("test-settlement", "payout-race", Long.toString(f.payout())));
            });
            assertTrue(paymentStarted.await(5, TimeUnit.SECONDS));
            try {
                // 두 번째 DB 연결은 같은 주문 잠금 때문에 반환이 끝날 때까지 기다린다.
                assertThrows(TimeoutException.class, () -> payoutFuture.get(250, TimeUnit.MILLISECONDS));
            } finally {
                releaseCommit.countDown();
            }
            assertEquals("SUCCEEDED", refundFuture.get(5, TimeUnit.SECONDS).status());
            assertEquals("PAYOUT_NOT_APPROVED", payoutFuture.get(5, TimeUnit.SECONDS).code());
            assertReturned(f, r, "0");
        } finally {
            releaseCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
            cleanRefundFixture(f, r);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 정상 반환 응답을 다시 조회하고 권한·요청 주체·입력과 DB 기록 불변을 확인합니다.
     */
    @Test
    void readsRefundByInstructionOnlyForItsRequester() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        var r = prepareRefund(f);
        var mvc = standaloneSetup(new CoreRefundController(refund))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String path = "/api/core/refunds/by-instruction";
        String id = Long.toString(r.id());

        mvc.perform(get(path).param("refund_id", id)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).param("refund_id", id).principal(() -> "operator"))
            .andExpect(status().isForbidden());
        mvc.perform(refundLookup("test-settlement")).andExpect(status().isBadRequest());
        for (String invalid : List.of("", "abc", "0", "-1", "9223372036854775808")) {
            mvc.perform(refundLookup("test-settlement").param("refund_id", invalid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        String missing = mvc.perform(refundLookup("test-settlement").param("refund_id", id))
            .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        // 반환 요청이 성공한 뒤 응답을 놓쳤다고 가정하고, GET으로 기존 결과를 다시 읽는다.
        String executed = mvc.perform(refundRequest("refund-lookup", "{\"refund_id\":\"" + id + "\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String queried = mvc.perform(refundLookup("test-settlement").param("refund_id", id))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.amount").value("50000"))
            .andReturn().getResponse().getContentAsString();
        assertEquals(executed, queried);
        assertEquals(missing, mvc.perform(refundLookup("other-settlement").param("refund_id", id))
            .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString());
        assertReturned(f, r, "0");
        assertEquals(1, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_refund_request WHERE refund_id = ?
            """, Integer.class, r.id()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환의 대기·실패 기록을 조회해도 새 원장이 생기지 않는지 검사합니다.
     */
    @Test
    void refundLookupReadsPendingAndFailedWithoutExecuting() throws Exception {
        Fixture f = prepare();
        var r = prepareRefund(f);
        var mvc = standaloneSetup(new CoreRefundController(refund))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String id = Long.toString(r.id());
        // 아직 돈이 이동하지 않은 기존 결과를 이 테스트가 실제 MySQL에 준비한다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_refund
                (refund_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status,
                 attempt_count, requested_at, payment_record_id)
            VALUES (?, ?, ?, ?, 50000, ?, 'PENDING', 1, '2026-11-30 01:02:03.456', ?)
            """, r.id(), f.deposit(), f.fund(), r.recipient(), "b".repeat(64), f.payment());
        mvc.perform(refundLookup("test-settlement").param("refund_id", id)).andExpect(status().isNotFound());
        refundRepository.lockRequest(sha256Field("test-settlement"), sha256Field("refund-fixture"),
            r.id(), LocalDateTime.of(2026, 11, 30, 1, 2, 3));
        mvc.perform(refundLookup("test-settlement").param("refund_id", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.requested_at").value("2026-11-30T01:02:03.456Z"))
            .andExpect(jsonPath("$.completed_at").value(org.hamcrest.Matchers.nullValue()));
        jdbc.update("UPDATE bank_core_db.core_refund SET status = 'FAILED', failure_reason = '테스트 실패' WHERE refund_id = ?", r.id());
        mvc.perform(refundLookup("test-settlement").param("refund_id", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.failure_reason").value("테스트 실패"));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE refund_id = ?
            """, Integer.class, r.id()));
        assertEquals("200000", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
    }

    // 정산계 내부 역할은 테스트 요청에만 설정한다.
    private MockHttpServletRequestBuilder refundLookup(String actor) {
        return get("/api/core/refunds/by-instruction").with(mock -> {
            mock.setUserPrincipal(() -> actor);
            mock.addUserRole("SETTLEMENT_INTERNAL");
            return mock;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 운영자 반환 상세·목록의 권한, 검색, 시간 경계, 페이지를 MySQL에서 확인합니다.
     */
    @Test
    void operatorReadsRefundDetailsAndPages() throws Exception {
        Fixture f = prepare();
        Fixture second = prepare();
        var r = prepareRefund(f);
        var other = prepareRefund(second);
        // 같은 요청 시각의 반환 두 건을 만들고, 테스트 PG 하나에 묶어 정렬과 필터를 확인한다.
        jdbc.update("UPDATE bank_core_db.core_deposit SET pg_id = ? WHERE deposit_id = ?", r.pgId(), second.deposit());
        seedRefundForOperator(f, r, "FAILED");
        seedRefundForOperator(second, other, "PENDING");
        var mvc = standaloneSetup(new CoreRefundController(refund))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        String path = "/api/core/refunds";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path + "/{id}", r.id())).andExpect(status().isUnauthorized());
        mvc.perform(get(path).principal(() -> "ordinary-user")).andExpect(status().isForbidden());
        mvc.perform(refundLookup("test-settlement").param("refund_id", Long.toString(r.id())))
            .andExpect(status().isNotFound()); // 내부 조회에는 해당 주체의 요청 기록이 필요하다.
        mvc.perform(operatorTransfer(get(path + "/{id}", r.id()))).andExpect(status().isOk())
            .andExpect(jsonPath("$.refund_id").value(Long.toString(r.id())))
            .andExpect(jsonPath("$.payment_record_id").value(Long.toString(f.payment())))
            .andExpect(jsonPath("$.amount").value("50000"))
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.failure_reason").value("테스트 반환 실패"));
        mvc.perform(operatorTransfer(get(path + "/{id}", "bad-id"))).andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(path + "/{id}", Long.MAX_VALUE))).andExpect(status().isNotFound());

        mvc.perform(operatorTransfer(get(path)).param("pg_id", r.pgId()).param("size", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.items[0].refund_id").value(Long.toString(other.id())));
        mvc.perform(operatorTransfer(get(path)).param("pg_id", r.pgId()).param("size", "1").param("page", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.items[0].refund_id").value(Long.toString(r.id())));
        mvc.perform(operatorTransfer(get(path)).param("pg_id", r.pgId()).param("deposit_id", Long.toString(f.deposit()))
                .param("status", "FAILED").param("from", "2026-11-30T01:02:03.123Z").param("to", "2026-11-30T01:02:03.124Z"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.size").value(20));
        mvc.perform(operatorTransfer(get(path)).param("pg_id", r.pgId()).param("to", "2026-11-30T01:02:03.123Z"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(operatorTransfer(get(path)).param("pg_id", other.pgId()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        for (String[] input : new String[][] {{"page", "-1"}, {"size", "101"}, {"status", "UNKNOWN"},
                {"deposit_id", "x"}, {"from", "2026-11-30"}, {"pg_id", " "}}) {
            mvc.perform(operatorTransfer(get(path)).param(input[0], input[1])).andExpect(status().isBadRequest());
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 상태와 실패 사유를 확인할 수 있는 조회 테스트 자료를 준비합니다.
     */
    private void seedRefundForOperator(Fixture f, RefundFixture r, String status) {
        jdbc.update("""
            INSERT INTO bank_core_db.core_refund
                (refund_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status,
                 attempt_count, failure_reason, requested_at, payment_record_id)
            VALUES (?, ?, ?, ?, 50000, ?, ?, 1, ?, '2026-11-30 01:02:03.123', ?)
            """, r.id(), f.deposit(), f.fund(), r.recipient(), "a".repeat(64), status,
            "FAILED".equals(status) ? "테스트 반환 실패" : null, f.payment());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 재시도의 HTTP 계약과 기존 이력 보존, 중복 방지를 확인합니다.
     */
    @Test
    void retriesOnlyConfirmedRefundFailure() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        var r = prepareRefund(f);
        var mvc = standaloneSetup(new CoreRefundController(refund))
            .setControllerAdvice(new CoreTransferExceptionHandler()).build();
        var path = "/api/core/refunds/{id}/retry";
        String body = "{\"reason\":\"원인 해결 확인\",\"expected_status\":\"FAILED\"}";
        mvc.perform(post(path, r.id()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        mvc.perform(retryRefundRequest(r.id(), "before", body)).andExpect(status().isNotFound());
        seedRefundForOperator(f, r, "PENDING");
        mvc.perform(retryRefundRequest(r.id(), "pending", body))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REFUND_PENDING"));
        jdbc.update("UPDATE bank_core_db.core_refund SET status='FAILED', amount=49999 WHERE refund_id=?", r.id());
        mvc.perform(retryRefundRequest(r.id(), "amount-conflict", body))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORIGINAL_REFUND_CONFLICT"));
        jdbc.update("UPDATE bank_core_db.core_refund SET amount=50000 WHERE refund_id=?", r.id());

        String result = mvc.perform(retryRefundRequest(r.id(), "refund-retry", body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.attempt_count").value(2))
            .andExpect(jsonPath("$.requested_at").value("2026-11-30T01:02:03.123Z"))
            .andReturn().getResponse().getContentAsString();
        assertEquals(result, mvc.perform(retryRefundRequest(r.id(), "refund-retry", body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(retryRefundRequest(r.id(), "refund-retry", body.replace("원인 해결 확인", "다른 사유")))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertReturned(f, r, "0");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 원장 쓰기가 실패하면 기존 실패 기록을 유지하고 이후 동시 재시도도 한 번만 확정하는지 확인합니다.
     */
    @Test
    void rollsBackAndSerializesRefundRetries() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        reservation.reserve(f.payout());
        var r = prepareRefund(f);
        seedRefundForOperator(f, r, "FAILED");
        commitFixtures();
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var failOnce = new java.util.concurrent.atomic.AtomicBoolean(true);
            // 실제 반환 상태와 첫 원장을 쓴 뒤 두 번째 원장만 한 번 실패시킨다.
            doAnswer(call -> {
                if (failOnce.getAndSet(false)) {
                    throw new DataAccessResourceFailureException("테스트용 반환 재시도 원장 오류");
                }
                return call.callRealMethod();
            }).when(refundRepository).insertLedger(eq(r.id()), eq(r.recipient()), eq("CREDIT"),
                any(BigDecimal.class), any(LocalDateTime.class));
            var body = new com.woori.wooriduri.corebank.dto.CoreRefundRetryRequest("원인 해결 확인", "FAILED");
            String id = Long.toString(r.id());
            assertThrows(DataAccessResourceFailureException.class,
                () -> refund.retry("test-settlement", "retry-rollback", id, body));
            assertEquals("FAILED:1", jdbc.queryForObject("""
                SELECT CONCAT(status, ':', attempt_count) FROM bank_core_db.core_refund WHERE refund_id=?
                """, String.class, r.id()));
            assertReservationTotals(f, "30000");
            assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE refund_id=?
                """, Integer.class, r.id()));
            var first = executor.submit(() -> {
                await(start);
                return refund.retry("test-settlement", "retry-rollback", id, body);
            });
            var second = executor.submit(() -> {
                await(start);
                return refund.retry("test-settlement", "retry-other", id, body);
            });
            start.countDown();
            var result = first.get(10, TimeUnit.SECONDS);
            assertEquals(result, second.get(10, TimeUnit.SECONDS));
            assertEquals(2, result.attemptCount());
            assertReturned(f, r, "0");
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
            cleanRefundFixture(f, r);
        }
    }

    // 실제 서버 인증을 변경하지 않고 테스트 요청에만 정산계 역할을 넣는다.
    private MockHttpServletRequestBuilder retryRefundRequest(long id, String key, String body) {
        return post("/api/core/refunds/{id}/retry", id).contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", key).content(body).with(mock -> {
                mock.setUserPrincipal(() -> "test-settlement");
                mock.addUserRole("SETTLEMENT_INTERNAL");
                return mock;
            });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 계좌별 원장이 거래 방향·기간·페이지·권한을 정확히 적용하는지 확인합니다.
     */
    @Test
    void readsAccountLedgerWithoutMixingOtherAccounts() throws Exception {
        Fixture f = prepare();
        makeReady(f);
        var r = prepareRefund(f);
        // 저장된 입금 원장과 서비스가 실제 반영한 반환 원장을 함께 조회한다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_ledger_entry
                (deposit_id, account_id, entry_side, amount, balance_after, occurred_at)
            VALUES (?, ?, 'CREDIT', 50000, 200000, '2026-11-30 01:02:03.123'),
                   (?, ?, 'DEBIT', 50000, -200000, '2026-11-30 01:02:03.123')
            """, f.deposit(), f.fund(), f.deposit(), f.clearing());
        refund.execute("test-settlement", "ledger-fixture", Long.toString(r.id()));
        var mvc = standaloneSetup(new com.woori.wooriduri.corebank.controller.CoreLedgerController(ledger))
            .setControllerAdvice(new com.woori.wooriduri.corebank.controller.CoreDepositQueryExceptionHandler()).build();
        String path = "/api/core/accounts/{id}/ledger-entries";

        mvc.perform(get(path, f.fund())).andExpect(status().isUnauthorized());
        mvc.perform(get(path, f.fund()).principal(() -> "ordinary-user")).andExpect(status().isForbidden());
        mvc.perform(operatorTransfer(get(path, Long.MAX_VALUE))).andExpect(status().isNotFound());
        mvc.perform(operatorTransfer(get(path, "bad-id"))).andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(path, f.fund())).param("entry_side", "UNKNOWN"))
            .andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(path, f.fund())).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(path, f.recipient()))).andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(operatorTransfer(get(path, f.fund())).param("size", "1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].refund_id").value(Long.toString(r.id())))
            .andExpect(jsonPath("$.items[0].entry_side").value("DEBIT"));
        mvc.perform(operatorTransfer(get(path, f.fund())).param("page", "1").param("size", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].deposit_id").value(Long.toString(f.deposit())));
        mvc.perform(operatorTransfer(get(path, f.fund())).param("entry_side", "CREDIT")
                .param("from", "2026-11-30T01:02:03.123Z").param("to", "2026-11-30T01:02:03.124Z"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].amount").value("50000"))
            .andExpect(jsonPath("$.items[0].refund_id").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.items[0].occurred_at").value("2026-11-30T01:02:03.123Z"));
        mvc.perform(operatorTransfer(get(path, f.fund())).param("to", "2026-11-30T01:02:03.123Z"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(operatorTransfer(get(path, f.clearing()))).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].balance_after").value("-200000"));
        // 같은 입금의 두 원장 행을 전체 목록에서 확인하고 계좌 조건을 더해 한 행으로 좁힌다.
        String all = "/api/core/ledger-entries";
        mvc.perform(get(all)).andExpect(status().isUnauthorized());
        mvc.perform(get(all).principal(() -> "ordinary-user")).andExpect(status().isForbidden());
        mvc.perform(operatorTransfer(get(all)).param("payout_id", "-1")).andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(all)).param("deposit_id", Long.toString(f.deposit()))
                .param("from", "2026-11-30T01:02:03.123Z").param("to", "2026-11-30T01:02:03.124Z")
                .param("size", "1").param("page", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.items[0].account_id").value(Long.toString(f.fund())));
        mvc.perform(operatorTransfer(get(all)).param("deposit_id", Long.toString(f.deposit()))
                .param("account_id", Long.toString(f.clearing())).param("to", "2026-11-30T01:02:03.124Z"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].entry_side").value("DEBIT"));
        mvc.perform(operatorTransfer(get(all)).param("refund_id", Long.toString(r.id())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2));
        mvc.perform(operatorTransfer(get(all)).param("payout_id", Long.toString(Long.MAX_VALUE)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        // 입금의 두 원장 행 중 상대계정 행을 골라 상세 응답과 오류 응답을 확인한다.
        long entryId = jdbc.queryForObject("""
            SELECT entry_id FROM bank_core_db.core_ledger_entry WHERE deposit_id = ? AND account_id = ?
            """, Long.class, f.deposit(), f.clearing());
        String detail = "/api/core/ledger-entries/{id}";
        mvc.perform(get(detail, entryId)).andExpect(status().isUnauthorized());
        mvc.perform(get(detail, entryId).principal(() -> "ordinary-user")).andExpect(status().isForbidden());
        mvc.perform(operatorTransfer(get(detail, "bad-id"))).andExpect(status().isBadRequest());
        mvc.perform(operatorTransfer(get(detail, Long.MAX_VALUE))).andExpect(status().isNotFound());
        mvc.perform(operatorTransfer(get(detail, entryId))).andExpect(status().isOk())
            .andExpect(jsonPath("$.entry_id").value(Long.toString(entryId)))
            .andExpect(jsonPath("$.deposit_id").value(Long.toString(f.deposit())))
            .andExpect(jsonPath("$.account_id").value(Long.toString(f.clearing())))
            .andExpect(jsonPath("$.entry_side").value("DEBIT"))
            .andExpect(jsonPath("$.transfer_payout_id").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.refund_id").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.amount").value("50000"))
            .andExpect(jsonPath("$.balance_after").value("-200000"))
            .andExpect(jsonPath("$.occurred_at").value("2026-11-30T01:02:03.123Z"));
        assertReturned(f, r, "0");
    }

    @Test
    void postsRealDepositThenPaysAfterReconciliation() {
        Fixture f = prepare(true);
        try {
        assertPostedAndPending(f);
        // 팀 정산계가 대사를 끝내고 승인한 상태를 테스트 DB에 준비한다.
        makeReady(f);
        transfer.execute("test-settlement", "integration-pay", Long.toString(f.payout()));
        assertCompletedTransfer(f);
        // 이미 지급한 결제에는 전액 반환 요청이 들어와도 돈을 또 내보내지 않는다.
        var r = prepareRefund(f);
        assertRefundBlocked("REFUND_ALREADY_PAID", r, "integration-paid");
        assertEquals(0, countRefunds(r));
        assertCompletedTransfer(f);
        } finally {
            cleanExternalRefundFixtures(null, f);
        }
    }

    @Test
    void postsRealDepositThenReturnsBeforePayout() {
        Fixture f = prepare(true);
        try {
        assertPostedAndPending(f);
        makeReady(f);
        reservation.reserve(f.payout());
        // 지급 전에 반환하면 예약이 풀리고, PG 반환계좌로 5만 원이 기록된다.
        var r = prepareRefund(f);
        refund.execute("test-settlement", "integration-return", Long.toString(r.id()));
        assertReturned(f, r, "0");
        } finally {
            cleanExternalRefundFixtures(null, f);
        }
    }

    private void assertPostedAndPending(Fixture f) {
        assertEquals("SUCCEEDED:PENDING", jdbc.queryForObject("""
            SELECT CONCAT(deposit_status, ':', reconciliation_status)
            FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, String.class, f.deposit()));
        assertEquals(List.of("DEBIT:50000:-200000", "CREDIT:50000:200000"), jdbc.queryForList("""
            SELECT CONCAT(entry_side, ':', amount, ':', balance_after)
            FROM bank_core_db.core_ledger_entry WHERE deposit_id = ? ORDER BY entry_id
            """, String.class, f.deposit()));
        assertBlocked("DEPOSIT_NOT_MATCHED", f);
    }

    /** 플랫폼 몫 지급 후 취소 거절과 은행 반환 이후 PG 완료 반영을 MySQL에서 검증한다. */
    @Test
    void separatesExternalCancellationBankReturnAndCustomerRefund() throws Exception {
        Fixture paid = prepare();
        Fixture waiting = null;
        Long returnAccount = null;
        try {
        makeReady(paid);
        transfer.execute("test-settlement", "external-paid-" + paid.payout(), Long.toString(paid.payout()));
        var paidFields = externalRefundFields(paid);
        var paidImporter = externalRefundImporter(paidFields, null);
        paidImporter.collectRequests();
        assertEquals("REJECTED:REFUND_ALREADY_PAID", jdbc.queryForObject("""
            SELECT CONCAT(status, ':', reason) FROM bank_settlement_db.settlement_refund
            WHERE payment_record_id = ?
            """, String.class, paid.payment()));
        assertCompletedTransfer(paid);

        waiting = prepare();
        makeReady(waiting);
        String testPg = "TEST-REFUND-" + UUID.randomUUID();
        jdbc.update("UPDATE bank_core_db.core_deposit SET pg_id = ? WHERE deposit_id = ?", testPg, waiting.deposit());
        jdbc.update("UPDATE bank_interface_db.interface_pg_batch SET pg_id = ? WHERE batch_record_id = ?", testPg, waiting.batch());
        jdbc.update("UPDATE bank_interface_db.interface_pg_payment SET pg_id = ? WHERE payment_record_id = ?", testPg, waiting.payment());
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET pg_id = ? WHERE order_record_id = ?", testPg, waiting.order());
        var fields = externalRefundFields(waiting);
        var importer = externalRefundImporter(fields, fields, false, testPg);
        importer.collectRequests();
        importer.collectRequests();
        long refundId = jdbc.queryForObject("""
            SELECT refund_id FROM bank_settlement_db.settlement_refund
            WHERE payment_record_id = ? AND status = 'REQUESTED'
            """, Long.class, waiting.payment());
        // 은행 반환보다 먼저 온 PG 성공 결과는 보관하되 완료 처리하지 않는다.
        importer.collectResults();
        assertEquals("REQUESTED", externalRefundStatus(refundId));

        // 정산계 승인과 PG 반환 계좌 설정은 팀 연동 전이므로 테스트에서 준비한다.
        long account = addAccount("SIM-" + UUID.randomUUID(), "PG_RETURN", 0);
        returnAccount = account;
        jdbc.update("UPDATE bank_core_db.core_account SET owner_ref = ? WHERE account_id = ?", testPg, account);
        jdbc.update("UPDATE bank_settlement_db.settlement_refund SET status = 'APPROVED' WHERE refund_id = ?", refundId);
        refund.execute("test-settlement", "external-return-" + refundId, Long.toString(refundId));
        assertEquals("BANK_RETURNED", externalRefundStatus(refundId));
        importer.collectResults();
        importer.collectResults();
        assertEquals("COMPLETED", externalRefundStatus(refundId));
        // 고객 환불까지 끝난 뒤에도 은행 반환 회신을 한 번 만들고 재실행 때 보존한다.
        var replies = new com.woori.wooriduri.external.service.ExternalRefundReplyService(jdbc);
        replies.enqueue();
        replies.enqueue();
        assertEquals(1, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_interface_db.interface_message
            WHERE direction = 'OUT' AND peer_type = 'PG' AND peer_id = ?
              AND message_type = 'REFUND_RESULT' AND external_id = ?
              AND status = 'PENDING' AND payload->>'$.amount' = '50000'
            """, Integer.class, testPg, refundId + ":BANK_RETURNED"));
        assertEquals(1, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_interface_db.interface_message
            WHERE direction = 'OUT' AND peer_type = 'PLATFORM' AND peer_id = ?
              AND message_type = 'REFUND_HOLD_RESULT'
              AND payload->>'$.reason' = 'REFUND_ALREADY_PAID'
            """, Integer.class, paidFields));
        assertEquals(2, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE refund_id = ?
            """, Integer.class, refundId));
        } finally {
            cleanExternalRefundFixtures(returnAccount, paid, waiting);
        }
    }

    /** PG 미송금 확정과 정산계 승인이 있어야 반환 원장 없이 환불을 완료한다. */
    @Test
    void completesUnremittedRefundOnlyWithExclusionAndApproval() throws Exception {
        Fixture f = prepare();
        try {
        // 기존 지급 테스트용 결제에서 입금 귀속을 떼어 미송금 결제를 준비한다.
        jdbc.update("""
            UPDATE bank_interface_db.interface_pg_payment SET deposit_id = NULL, allocated_amount = NULL
            WHERE payment_record_id = ?
            """, f.payment());
        jdbc.update("DELETE FROM bank_settlement_db.pg_settlement_reconciliations WHERE batch_item_id = ?", f.batchItem());
        jdbc.update("DELETE FROM bank_interface_db.interface_pg_batch_item WHERE batch_item_id = ?", f.batchItem());
        String order = externalRefundFields(f);
        var importer = externalRefundImporter(order, order, true, "TEST-PG");
        importer.collectRequests();
        long id = jdbc.queryForObject("""
            SELECT refund_id FROM bank_settlement_db.settlement_refund WHERE payment_record_id = ?
            """, Long.class, f.payment());
        importer.collectResults();
        assertEquals("REQUESTED", externalRefundStatus(id));
        jdbc.update("UPDATE bank_settlement_db.settlement_refund SET status = 'APPROVED' WHERE refund_id = ?", id);
        importer.collectResults();
        importer.collectResults();
        assertEquals("COMPLETED", externalRefundStatus(id));
        new com.woori.wooriduri.external.service.ExternalRefundReplyService(jdbc).enqueue();
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_interface_db.interface_message
            WHERE direction = 'OUT' AND peer_type = 'PG' AND external_id = ?
            """, Integer.class, id + ":BANK_RETURNED"));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE refund_id = ?
            """, Integer.class, id));
        } finally {
            cleanExternalRefundFixtures(null, f);
        }
    }

    private String externalRefundStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM bank_settlement_db.settlement_refund WHERE refund_id = ?",
            String.class, id);
    }

    private String externalRefundFields(Fixture fixture) {
        return jdbc.queryForObject("""
            SELECT order_id FROM bank_interface_db.interface_platform_order WHERE order_record_id = ?
            """, String.class, fixture.order());
    }

    private com.woori.wooriduri.external.service.ExternalRefundImportService externalRefundImporter(
            String order, String resultOrder) throws Exception {
        return externalRefundImporter(order, resultOrder, false, "TEST-PG");
    }

    private com.woori.wooriduri.external.service.ExternalRefundImportService externalRefundImporter(
            String order, String resultOrder, boolean exclusion, String pgId) throws Exception {
        var platformSource = org.mockito.Mockito.mock(JdbcTemplate.class);
        var pgSource = org.mockito.Mockito.mock(JdbcTemplate.class);
        var platformRow = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(platformRow.getLong(1)).thenReturn(1L);
        for (int column : new int[]{2, 3, 5, 6}) {
            org.mockito.Mockito.when(platformRow.getString(column)).thenReturn(order);
        }
        org.mockito.Mockito.when(platformRow.getString(4)).thenReturn(pgId);
        org.mockito.Mockito.when(platformRow.getBigDecimal(8)).thenReturn(new java.math.BigDecimal("50000"));
        // 원천 DB는 행 매핑으로 재현하고 실제 은행 DB에서 상태·원장을 검사한다.
        stubExternalRow(platformSource, platformRow);
        if (resultOrder != null) {
            var pgRow = org.mockito.Mockito.mock(java.sql.ResultSet.class);
            org.mockito.Mockito.when(pgRow.getLong(1)).thenReturn(1L);
            org.mockito.Mockito.when(pgRow.getString(2)).thenReturn(order);
            org.mockito.Mockito.when(pgRow.getString(3)).thenReturn("""
                {"pg_id":"%s","platform_code":"%s","payment_id":"%s","order_id":"%s",
                 "currency":"KRW","amount":"50000","status":"SUCCEEDED"}
                """.formatted(pgId, order, order, order));
            org.mockito.Mockito.when(pgRow.getString(4)).thenReturn(pgId);
            org.mockito.Mockito.when(pgRow.getString(5)).thenReturn(order);
            org.mockito.Mockito.when(pgRow.getString(6)).thenReturn("TEST-MID");
            org.mockito.Mockito.when(pgRow.getString(7)).thenReturn("REFUND_RESULT");
            if (exclusion) {
                var evidence = org.mockito.Mockito.mock(java.sql.ResultSet.class);
                org.mockito.Mockito.when(evidence.getLong(1)).thenReturn(2L);
                org.mockito.Mockito.when(evidence.getString(2)).thenReturn(order + "-excluded");
                String evidencePayload = pgRow.getString(3).replace("SUCCEEDED", "EXCLUDED");
                org.mockito.Mockito.when(evidence.getString(3)).thenReturn(evidencePayload);
                for (int column : new int[]{4, 5, 6}) {
                    String value = pgRow.getString(column);
                    org.mockito.Mockito.when(evidence.getString(column)).thenReturn(value);
                }
                org.mockito.Mockito.when(evidence.getString(7)).thenReturn("REFUND_REMITTANCE_EXCLUDED");
                // 결과가 확정 전문보다 먼저 도착하는 순서도 재현한다.
                stubExternalRow(pgSource, pgRow, evidence);
            } else {
                stubExternalRow(pgSource, pgRow);
            }
        }
        return new com.woori.wooriduri.external.service.ExternalRefundImportService(
            platformSource, pgSource, jdbc, jdbc.getDataSource(), externalRefundLocks, refundRepository,
            new tools.jackson.databind.ObjectMapper());
    }

    private void stubExternalRow(JdbcTemplate source, java.sql.ResultSet... rows) {
        org.mockito.Mockito.doAnswer(call -> {
            org.springframework.jdbc.core.RowMapper<?> mapper = call.getArgument(1);
            var mapped = new java.util.ArrayList<>();
            for (var row : rows) {
                mapped.add(mapper.mapRow(row, mapped.size()));
            }
            return mapped;
        }).when(source).query(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Object>>any(),
            org.mockito.ArgumentMatchers.any(Object[].class));
    }

    private int countRefunds(RefundFixture r) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_refund WHERE refund_id = ?", Integer.class, r.id());
    }

    private void assertRefundBlocked(String code, RefundFixture r, String key) {
        assertEquals(code, assertThrows(CoreDepositException.class,
            () -> refund.execute("test-settlement", key, Long.toString(r.id()))).code());
    }

    // 정산계 내부 역할은 테스트 요청에서만 설정한다.
    private MockHttpServletRequestBuilder refundRequest(String key, String body) {
        var request = post("/api/core/refunds").contentType(MediaType.APPLICATION_JSON).content(body).with(mock -> {
            mock.setUserPrincipal(() -> "test-settlement");
            mock.addUserRole("SETTLEMENT_INTERNAL");
            return mock;
        });
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    private record RefundFixture(long id, long recipient, String pgId) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 테스트 주문에 실제 PG 코드와 승인된 전액 반환 지시를 연결합니다.
     */
    private RefundFixture prepareRefund(Fixture f) {
        String pgId = "TEST-RETURN-" + UUID.randomUUID();
        jdbc.update("UPDATE bank_core_db.core_deposit SET pg_id = ? WHERE deposit_id = ?", pgId, f.deposit());
        jdbc.update("UPDATE bank_interface_db.interface_pg_batch SET pg_id = ? WHERE batch_record_id = ?", pgId, f.batch());
        jdbc.update("UPDATE bank_interface_db.interface_pg_payment SET pg_id = ? WHERE payment_record_id = ?", pgId, f.payment());
        jdbc.update("UPDATE bank_interface_db.interface_platform_order SET pg_id = ? WHERE order_record_id = ?", pgId, f.order());
        long recipient = addAccount("SIM-" + UUID.randomUUID(), "PG_RETURN", 0);
        jdbc.update("UPDATE bank_core_db.core_account SET owner_ref = ? WHERE account_id = ?", pgId, recipient);
        long id = insert("""
            INSERT INTO bank_settlement_db.settlement_refund
                (payment_record_id, order_record_id, amount, status, requested_at, updated_at)
            VALUES (?, ?, 50000, 'APPROVED', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
            """, f.payment(), f.order());
        return new RefundFixture(id, recipient, pgId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 승인 주문 취소·전액 반환·잔액·원장·지급 건수를 실제 DB에서 확인합니다.
     */
    private void assertReturned(Fixture f, RefundFixture r, String remainingHeld) {
        assertEquals("BANK_RETURNED", jdbc.queryForObject("""
            SELECT status FROM bank_settlement_db.settlement_refund WHERE refund_id = ?
            """, String.class, r.id()));
        assertEquals(List.of("CANCELED:0", "CANCELED:0"), jdbc.queryForList("""
            SELECT CONCAT(status, ':', reserved_amount) FROM bank_settlement_db.settlement_payout_instruction
            WHERE payout_id IN (?, ?) ORDER BY payout_id
            """, String.class, f.payout(), f.otherPayout()));
        assertEquals("0:50000", jdbc.queryForObject("""
            SELECT CONCAT(reserved_amount, ':', returned_amount) FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, String.class, f.deposit()));
        assertEquals("150000:" + remainingHeld, jdbc.queryForObject("""
            SELECT CONCAT(balance, ':', held_balance) FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
        assertEquals("50000", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, r.recipient()));
        assertEquals(List.of("DEBIT:50000:150000", "CREDIT:50000:50000"), jdbc.queryForList("""
            SELECT CONCAT(entry_side, ':', amount, ':', balance_after)
            FROM bank_core_db.core_ledger_entry WHERE refund_id = ? ORDER BY entry_id
            """, String.class, r.id()));
        assertEquals(1, countRefunds(r));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_transfer WHERE payout_id IN (?, ?)
            """, Integer.class, f.payout(), f.otherPayout()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 별도 연결에서 사용하기 위해 커밋한 가상 반환과 가상 계좌만 제거합니다.
     */
    private void cleanRefundFixture(Fixture f, RefundFixture r) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("DELETE FROM bank_core_db.core_refund_request WHERE refund_id = ?", r.id());
            jdbc.update("DELETE FROM bank_core_db.core_ledger_entry WHERE refund_id = ?", r.id());
            jdbc.update("DELETE FROM bank_core_db.core_refund WHERE refund_id = ?", r.id());
            jdbc.update("DELETE FROM bank_settlement_db.settlement_refund WHERE refund_id = ?", r.id());
            jdbc.update("DELETE FROM bank_core_db.core_account WHERE account_id = ?", r.recipient());
        });
        cleanCommittedFixture(f);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 외부 환불 수집기·입금 서비스가 자체 트랜잭션으로 커밋해 테스트 롤백으로 지워지지 않는 가상 자료(업종·플랫폼·입점사·계좌·입금·송금·환불·전문)를 직접 제거합니다.
     */
    private void cleanExternalRefundFixtures(Long returnAccount, Fixture... fixtures) {
        // 남은 테스트 트랜잭션을 먼저 롤백해 잠금을 풀고, 이미 커밋된 행만 따로 지운다.
        if (TestTransaction.isActive()) {
            TestTransaction.flagForRollback();
            TestTransaction.end();
        }
        for (Fixture f : fixtures) {
            if (f == null) continue;
            // 주문 행이 롤백됐을 수도 있어 목록으로 조회한다.
            String order = jdbc.queryForList("""
                SELECT order_id FROM bank_interface_db.interface_platform_order WHERE order_record_id = ?
                """, String.class, f.order()).stream().findFirst().orElse("-");
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                for (Long refundId : jdbc.queryForList("""
                    SELECT refund_id FROM bank_settlement_db.settlement_refund WHERE payment_record_id = ?
                    """, Long.class, f.payment())) {
                    jdbc.update("DELETE FROM bank_core_db.core_refund_request WHERE refund_id = ?", refundId);
                    jdbc.update("DELETE FROM bank_core_db.core_ledger_entry WHERE refund_id = ?", refundId);
                    jdbc.update("DELETE FROM bank_core_db.core_refund WHERE refund_id = ?", refundId);
                    // 이 환불의 회신 전문만 지운다(다른 자료의 같은 번호 접두어 전문은 건드리지 않음).
                    jdbc.update("""
                        DELETE FROM bank_interface_db.interface_message
                        WHERE direction = 'OUT' AND message_type LIKE '%REFUND%' AND external_id LIKE ?
                        """, refundId + ":%");
                }
                jdbc.update("DELETE FROM bank_settlement_db.settlement_refund WHERE payment_record_id = ?", f.payment());
                // 실제 입금 서비스로 반영한 입금의 원장·요청 기록을 지운다(입금 자체는 cleanCommittedFixture가 지움).
                jdbc.update("DELETE FROM bank_core_db.core_ledger_entry WHERE deposit_id = ?", f.deposit());
                jdbc.update("DELETE FROM bank_core_db.core_deposit_request WHERE deposit_id = ?", f.deposit());
                // 수집기·회신이 만든 환불 전문만 지운다. 준비 단계 전문은 cleanCommittedFixture가 외래키 순서대로 지운다.
                jdbc.update("""
                    DELETE FROM bank_interface_db.interface_message
                    WHERE message_type LIKE '%REFUND%' AND message_id <> ?
                      AND (external_id = ? OR external_id LIKE ? OR peer_id = ?)
                    """, f.message(), order, order + "-%", order);
            });
            cleanCommittedFixture(f);
        }
        if (returnAccount != null)
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                jdbc.update("DELETE FROM bank_core_db.core_account WHERE account_id = ?", returnAccount));
    }

    private MockHttpServletRequestBuilder transferRequest(String key, String body) {
        var request = post("/api/core/transfers").contentType(MediaType.APPLICATION_JSON).content(body).with(mock -> {
            mock.setUserPrincipal(() -> "test-settlement");
            mock.addUserRole("SETTLEMENT_INTERNAL");
            return mock;
        });
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약 해제·잔액 이동·지급 상태·두 원장이 서로 일치하는지 검사합니다.
     */
    private void assertCompletedTransfer(Fixture f) {
        assertCompletedTransfer(f, 1);
    }

    private void assertCompletedTransfer(Fixture f, int attempts) {
        assertEquals("PAID:0", jdbc.queryForObject("""
            SELECT CONCAT(status, ':', reserved_amount) FROM bank_settlement_db.settlement_payout_instruction
            WHERE payout_id = ?
            """, String.class, f.payout()));
        assertEquals("170000:0", jdbc.queryForObject("""
            SELECT CONCAT(balance, ':', held_balance) FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
        assertEquals("30000", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.recipient()));
        assertEquals("0:30000", jdbc.queryForObject("""
            SELECT CONCAT(reserved_amount, ':', paid_amount) FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, String.class, f.deposit()));
        assertEquals(List.of("DEBIT:30000:170000", "CREDIT:30000:30000"), jdbc.queryForList("""
            SELECT CONCAT(entry_side, ':', amount, ':', balance_after)
            FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id = ? ORDER BY entry_id
            """, String.class, f.payout()));
        assertEquals(1, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_transfer WHERE payout_id = ? AND status = 'SUCCEEDED' AND attempt_count = ?
            """, Integer.class, f.payout(), attempts));
    }

    private void makeReady(Fixture f) {
        // 정산계 대사 결과를 대신 준비한다. 일치 상태와 근거 PG 명세가 함께 필요하다.
        jdbc.update("""
            UPDATE bank_core_db.core_deposit SET reconciliation_status = 'MATCHED', manifest_message_id = ?
            WHERE deposit_id = ?
            """, f.message(), f.deposit());
        jdbc.update("""
            UPDATE bank_settlement_db.settlement_payout_instruction SET status = 'SCHEDULED', reserved_amount = 0
            WHERE payout_id = ?
            """, f.otherPayout());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약 금액 세 곳의 일치와 실제 잔액·이체·원장 불변을 검사합니다.
     */
    private void assertReservationTotals(Fixture f, String expected) {
        assertEquals(expected, jdbc.queryForObject("""
            SELECT reserved_amount FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id = ?
            """, String.class, f.payout()));
        assertEquals(expected, jdbc.queryForObject("""
            SELECT reserved_amount FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, String.class, f.deposit()));
        assertEquals(expected, jdbc.queryForObject("""
            SELECT held_balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
        assertEquals("200000", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.fund()));
        assertEquals("0", jdbc.queryForObject("""
            SELECT balance FROM bank_core_db.core_account WHERE account_id = ?
            """, String.class, f.recipient()));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_transfer WHERE payout_id IN (?, ?)
            """, Integer.class, f.payout(), f.otherPayout()));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_ledger_entry
            WHERE account_id = ? AND transfer_payout_id IS NOT NULL
            """, Integer.class, f.fund()));
    }

    private void commitFixtures() {
        // 별도 DB 연결로 실행하는 스레드가 테스트 자료를 볼 수 있게 준비 행만 먼저 커밋한다.
        TestTransaction.flagForCommit();
        TestTransaction.end();
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "예약 테스트 대기 시간이 지났다");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private void cleanCommittedFixture(Fixture f) {
        cleanCommittedFixture(f, null, null);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 커밋한 테스트 자료와 전용 업종만 외래키의 역순으로 제거합니다.
     */
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 해당 fixture의 템플릿만 제거하고 공유 업종과 다른 테스트의 템플릿을 보존합니다.
     */
    private void cleanCommittedFixture(Fixture f, Long merchantAccount, Long merchantCore) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("DELETE FROM bank_core_db.core_transfer_request WHERE payout_id IN (?, ?)", f.payout(), f.otherPayout());
            jdbc.update("DELETE FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id IN (?, ?)", f.payout(), f.otherPayout());
            jdbc.update("DELETE FROM bank_core_db.core_transfer WHERE payout_id IN (?, ?)", f.payout(), f.otherPayout());
            jdbc.update("DELETE FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id IN (?, ?)", f.payout(), f.otherPayout());
            jdbc.update("DELETE FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id = ?", f.item());
            jdbc.update("DELETE FROM bank_settlement_db.settlement_request WHERE request_id = ?", f.request());
            jdbc.update("DELETE FROM bank_settlement_db.trade_reconciliations WHERE trade_reconciliation_id = ?", f.trade());
            jdbc.update("DELETE FROM bank_settlement_db.platform_merchant_contract WHERE contract_id = ?", f.contract());
            jdbc.update("DELETE FROM bank_settlement_db.platform_template WHERE platform_id = ?", f.platform());
            jdbc.update("DELETE FROM bank_settlement_db.industry_template WHERE template_id = ?", f.industryTemplate());
            jdbc.update("UPDATE bank_settlement_db.platform SET settlement_account_id = NULL WHERE platform_id = ?", f.platform());
            jdbc.update("UPDATE bank_settlement_db.merchant SET settlement_account_id = NULL WHERE merchant_id = ?", f.merchant());
            jdbc.update("DELETE FROM bank_settlement_db.settlement_account WHERE account_id = ?", f.settlementAccount());
            if (merchantAccount != null) {
                jdbc.update("DELETE FROM bank_settlement_db.settlement_account WHERE account_id = ?", merchantAccount);
                jdbc.update("DELETE FROM bank_core_db.core_account WHERE account_id = ?", merchantCore);
            }
            jdbc.update("DELETE FROM bank_settlement_db.merchant WHERE merchant_id = ?", f.merchant());
            jdbc.update("DELETE FROM bank_settlement_db.platform WHERE platform_id = ?", f.platform());
            // 이 테스트가 만든 전용 업종만 지운다.
            jdbc.update("DELETE FROM bank_settlement_db.industry WHERE industry_id = ?", f.industry());
            jdbc.update("DELETE FROM bank_settlement_db.pg_settlement_reconciliations WHERE batch_item_id = ?", f.batchItem());
            jdbc.update("DELETE FROM bank_settlement_db.pg_deposit_reconciliations WHERE batch_record_id = ?", f.batch());
            jdbc.update("DELETE FROM bank_interface_db.interface_pg_batch_item WHERE batch_record_id = ?", f.batch());
            jdbc.update("DELETE FROM bank_interface_db.interface_pg_batch WHERE batch_record_id = ?", f.batch());
            jdbc.update("DELETE FROM bank_interface_db.interface_platform_order WHERE order_record_id = ?", f.order());
            jdbc.update("DELETE FROM bank_interface_db.interface_pg_payment WHERE payment_record_id = ?", f.payment());
            jdbc.update("DELETE FROM bank_core_db.core_deposit WHERE deposit_id = ?", f.deposit());
            jdbc.update("DELETE FROM bank_interface_db.interface_message WHERE message_id = ?", f.message());
            jdbc.update("DELETE FROM bank_core_db.core_account WHERE account_id IN (?, ?, ?)", f.fund(), f.clearing(), f.recipient());
        });
    }

    private void assertBlocked(String reason, Fixture f) {
        assertEquals(reason, assertThrows(CoreDepositException.class, () -> service.validateNewPayout(f.payout())).code());
    }

    // 커밋이 필요한 동시성 테스트는 각 테스트가 생성한 행 번호를 보관해서 종료 시 제거한다.
    private record Fixture(long payout, long otherPayout, long deposit, long item, long order, long recipient,
                           long fund, long clearing, long message, long payment, long batch, long batchItem,
                           long trade, long industry, long platform, long merchant, long settlementAccount,
                           long request, long contract, long industryTemplate) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 주문·결제·PG 명세·실제 입금·지급 지시를 외래키에 맞춰 테스트용으로 연결합니다.
     */
    private Fixture prepare() {
        return prepare(false);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 원천 버전 증거와 고유한 템플릿 버전을 사용해 기존 데이터와 충돌하지 않는 지급 fixture를 생성합니다.
     */
    private Fixture prepare(boolean postThroughService) {
        String code = UUID.randomUUID().toString().replace("-", "");
        String hash = "a".repeat(64);

        // 1. 입금을 받을 재원 계좌와 외부자금 상대계정, 지급 대상 계좌를 준비한다.
        // 공용 계좌에 기존 재원 15만 원이 있다고 가정하고, 새 입금 5만 원을 실제 서비스로 반영한다.
        long openingBalance = postThroughService ? 150000 : 200000;
        long fund = addAccount(code + "-FUND", "FUND", openingBalance);
        long clearing = addAccount(code + "-EXT", "EXTERNAL_CLEARING", -openingBalance);
        long recipient = addAccount(code + "-PLATFORM", "PLATFORM", 0);
        long message = insert("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', 'PG', 'TEST-PG', 'TEST', ?, JSON_OBJECT(), ?, 'PROCESSED', UTC_TIMESTAMP(3))
            """, code, hash);
        long deposit = postThroughService
            ? Long.parseLong(depositService.receive("test-bank-adapter", code,
                new CoreDepositCreateRequest(code, code, "TEST-PG", Long.toString(fund),
                    Long.toString(clearing), "50000", "KRW")).depositId())
            : insert("""
            INSERT INTO bank_core_db.core_deposit
                (external_deposit_id, pg_id, account_id, counter_account_id, amount, payload_hash, deposit_status,
                 deposited_at, bank_transaction_ref, manifest_message_id, reconciliation_status)
            VALUES (?, 'TEST-PG', ?, ?, 50000, ?, 'SUCCEEDED', UTC_TIMESTAMP(3), ?, ?, 'PENDING')
            """, code, fund, clearing, hash, code, message);

        // 2. PG 명세와 주문이 모두 같은 결제를 가리키도록 근거 행을 만든다.
        long payment = insert("""
            INSERT INTO bank_interface_db.interface_pg_payment
                (source_message_id, pg_id, payment_id, platform_id, order_id, pg_merchant_id,
                 amount_krw, pg_fee_krw, currency, payment_status, approved_at, source_revision, deposit_id, allocated_amount)
            VALUES (?, 'TEST-PG', ?, ?, ?, 'TEST-MID', 50000, 0, 'KRW', 'APPROVED', UTC_TIMESTAMP(3), 1, ?, 50000)
            """, message, code, code, code, deposit);
        long batch = insert("""
            INSERT INTO bank_interface_db.interface_pg_batch
                (message_id, pg_id, batch_id, platform_code, mid, account_ref, currency, declared_count, declared_amount)
            VALUES (?, 'TEST-PG', ?, ?, 'TEST-MID', ?, 'KRW', 1, 50000)
            """, message, code, code, code + "-FUND");
        long batchItem = insert("""
            INSERT INTO bank_interface_db.interface_pg_batch_item (batch_record_id, payment_id, statement_amount, statement_fee)
            VALUES (?, ?, 50000, 0)
            """, batch, code);
        jdbc.update("""
            INSERT INTO bank_settlement_db.pg_settlement_reconciliations
                (batch_item_id, calculated_pg_expected_amount, statement_pg_settlement_amount, calculated_pg_fee_amount,
                 statement_pg_fee_amount, status, input_snapshot, checked_at, payment_record_id)
            VALUES (?, 50000, 50000, 0, 0, 'MATCHED', JSON_OBJECT(), UTC_TIMESTAMP(3), ?)
            """, batchItem, payment);
        jdbc.update("""
            INSERT INTO bank_settlement_db.pg_deposit_reconciliations
                (batch_record_id, statement_pg_payout_amount, verified_bank_deposit_amount, core_posted_amount,
                 deposit_status, source_evidence, checked_at, deposit_id)
            VALUES (?, 50000, 50000, 50000, 'MATCHED', JSON_OBJECT(), UTC_TIMESTAMP(3), ?)
            """, batch, deposit);
        long order = insert("""
            INSERT INTO bank_interface_db.interface_platform_order
                (source_message_id, platform_id, order_id, merchant_id, pg_id, pg_payment_id, order_amount_krw,
                 canceled_amount_krw, currency, order_status, account_snapshot, source_revision, ordered_at)
            VALUES (?, ?, ?, ?, 'TEST-PG', ?, 50000, 0, 'KRW', 'COMPLETED',
                    JSON_OBJECT(), 1, UTC_TIMESTAMP(3))
            """, message, code, code, code, code);
        long trade = insert("""
            INSERT INTO bank_settlement_db.trade_reconciliations
                (platform_order_id, pg_payment_id, trade_status, platform_pg_expected_amount, pg_approved_amount,
                 platform_pg_cancelled_amount, pg_cancelled_amount, input_snapshot, checked_at)
            VALUES (?, ?, 'MATCHED', 50000, 50000, 0, 0, JSON_OBJECT('order_revision',1,'payment_revision',1), UTC_TIMESTAMP(3))
            """, order, payment);

        // 3. 승인 내역을 만들어 지급 지시 금액과 검증된 수취계좌까지 연결한다.
        long industry = insert("INSERT INTO bank_settlement_db.industry (industry_code, industry_name) VALUES (?, '테스트 업종')", code);
        long platform = insert("""
            INSERT INTO bank_settlement_db.platform (platform_code, platform_name, industry_id, status, created_at)
            VALUES (?, '테스트 플랫폼', ?, 'ACTIVE', UTC_TIMESTAMP(3))
            """, code, industry);
        long merchant = insert("""
            INSERT INTO bank_settlement_db.merchant
                (platform_id, external_merchant_id, merchant_code, merchant_name, status, created_at)
            VALUES (?, ?, ?, '테스트 입점사', 'ACTIVE', UTC_TIMESTAMP(3))
            """, platform, code, code);
        long settlementAccount = insert("""
            INSERT INTO bank_settlement_db.settlement_account
                (owner_type, bank_code, bank_name, account_number, account_holder, is_verified,
                 status, created_at, platform_id, core_account_id)
            VALUES ('PLATFORM', 'TEST', '모의 은행', 'TEST', '테스트', 1, 'ACTIVE', UTC_TIMESTAMP(3), ?, ?)
            """, platform, recipient);
        jdbc.update("UPDATE bank_settlement_db.platform SET settlement_account_id = ? WHERE platform_id = ?", settlementAccount, platform);
        long request = insert("""
            INSERT INTO bank_settlement_db.settlement_request (platform_id, external_request_id, received_at, status)
            VALUES (?, ?, UTC_TIMESTAMP(3), 'PROCESSING')
            """, platform, code);
        // 7-2 명세부터 계약은 플랫폼 템플릿을 반드시 참조한다. 지급 검증은 계약 상태와 무관하므로 초안으로 둔다.
        long industryTemplate = insert("""
            INSERT INTO bank_settlement_db.industry_template
                (industry_id, version, status, recipients, fee_policy, confirm_rule, settlement_cycle, custom_fields, law_refs)
            VALUES (?, ?, 'DRAFT', JSON_ARRAY(), JSON_OBJECT(), JSON_OBJECT(), JSON_OBJECT(), JSON_OBJECT(), JSON_ARRAY())
            """, industry, code);
        long platformTemplate = insert("""
            INSERT INTO bank_settlement_db.platform_template
                (platform_id, industry_template_id, version, status, override_fields, final_fields, created_at)
            VALUES (?, ?, 'TEST', 'DRAFT', JSON_OBJECT(), JSON_OBJECT(), UTC_TIMESTAMP(3))
            """, platform, industryTemplate);
        long contract = insert("""
            INSERT INTO bank_settlement_db.platform_merchant_contract
                (platform_id, platform_template_id, contract_version, created_at, merchant_id, status)
            VALUES (?, ?, 'TEST', UTC_TIMESTAMP(3), ?, 'DRAFT')
            """, platform, platformTemplate, merchant);
        long item = insert("""
            INSERT INTO bank_settlement_db.seller_settlement_items
                (trade_reconciliation_id, contract_id, eligibility_status, scheduled_payout_date, calculation_status,
                 settlement_base_amount, platform_fee_amount, seller_discount_burden_amount, seller_pg_fee_burden_amount,
                 seller_settlement_amount, input_snapshot, checked_at, request_id, merchant_id, approval_status,
                 approved_at, approval_mode, scheduled_at, platform_payout_amount, qualified_at)
            VALUES (?, ?, 'ELIGIBLE', UTC_DATE(), 'CALCULATED', 50000, 30000, 0, 0, 20000,
                    JSON_OBJECT('order_revision',1,'payment_revision',1), UTC_TIMESTAMP(3), ?, ?, 'APPROVED',
                    UTC_TIMESTAMP() - INTERVAL 2 HOUR, 'MANUAL', UTC_TIMESTAMP() - INTERVAL 1 HOUR, 30000,
                    UTC_TIMESTAMP() - INTERVAL 3 HOUR)
            """, trade, contract, request, merchant);
        long payout = insert("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, created_at)
            VALUES (?, ?, ?, ?, ?, 'PLATFORM', 30000, UTC_TIMESTAMP() - INTERVAL 1 HOUR, 'SCHEDULED', UTC_TIMESTAMP(3))
            """, item, deposit, settlementAccount, fund, recipient);
        // 과예약 제어를 검사하기 위해 이미 잡혀 있는 별도 예약을 준비한다.
        long otherPayout = insert("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, reserved_amount, created_at)
            VALUES (?, ?, ?, ?, ?, 'MERCHANT', 25000, UTC_TIMESTAMP() - INTERVAL 1 HOUR, 'RESERVED', 25000, UTC_TIMESTAMP(3))
            """, item, deposit, settlementAccount, fund, recipient);
        return new Fixture(payout, otherPayout, deposit, item, order, recipient, fund, clearing, message,
            payment, batch, batchItem, trade, industry, platform, merchant, settlementAccount,
            request, contract, industryTemplate);
    }

    private long addAccount(String number, String ownerType, long balance) {
        return insert("""
            INSERT INTO bank_core_db.core_account
                (owner_type, owner_ref, account_number, balance, held_balance, status, updated_at, holder_name, account_number_hmac)
            VALUES (?, 'TEST', ?, ?, 0, 'ACTIVE', UTC_TIMESTAMP(3), '가상 테스트 계좌', RANDOM_BYTES(32))
            """, ownerType, number, balance);
    }

    // 테스트 트랜잭션이 유지한 DB 연결에서 방금 저장된 행의 번호를 읽는다.
    private long insert(String sql, Object... arguments) {
        jdbc.update(sql, arguments);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
