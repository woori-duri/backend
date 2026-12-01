/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 실제 MySQL에서 합산 입금의 중복 방지·동시성·롤백·HTTP 계약을 검증합니다.
 */
package com.woori.wooriduri.corebank;

// 담당자: 최종관 / 날짜: 2026-12-01
// 테스트용 계좌는 최종 스키마의 필수 검색값에 서로 다른 임의 바이트를 넣는다.

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import com.woori.wooriduri.corebank.controller.*;
import com.woori.wooriduri.corebank.dto.*;
import com.woori.wooriduri.corebank.repository.CoreDepositRepository;
import com.woori.wooriduri.corebank.service.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

@SpringBootTest
class CoreDepositTest {
    @Autowired CoreDepositService service;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;
    @Autowired @Qualifier("bankDataSource") DataSource dataSource;
    long fund;
    long clearing;
    String prefix;
    MockMvc mvc;

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 테스트별 독립 가상 계좌를 준비합니다. 스레드별 실제 커밋을 확인하므로 테스트 전체를 롤백으로 감싸지 않습니다.
     */
    @BeforeEach
    void prepare() {
        prefix = "TEST-DEP-" + UUID.randomUUID();
        fund = account("FUND", "FUND");
        clearing = account("EXTERNAL_CLEARING", "CLEAR");
        mvc = standaloneSetup(new CoreDepositController(service))
            .setControllerAdvice(new CoreDepositExceptionHandler()).build();
    }

    // 이번 테스트가 생성한 두 계좌에 속한 데이터만 FK의 자식 → 부모 순서로 제거한다.
    // 기존 팀 데이터·다른 테스트의 계좌·전체 스키마를 삭제하지 않는다.
    @AfterEach
    void cleanOwnFixtures() {
        jdbc.update("DELETE FROM bank_core_db.core_ledger_entry WHERE account_id IN (?, ?)", fund, clearing);
        jdbc.update("DELETE r FROM bank_core_db.core_deposit_request r JOIN bank_core_db.core_deposit d ON r.deposit_id=d.deposit_id WHERE d.account_id = ?", fund);
        jdbc.update("DELETE FROM bank_core_db.core_deposit WHERE account_id = ?", fund);
        jdbc.update("DELETE FROM bank_core_db.core_account WHERE account_id IN (?, ?)", fund, clearing);
    }

    private long account(String type, String suffix) {
        String number = "SIM-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bank_core_db.core_account
                (owner_type, owner_ref, account_number, balance, held_balance, status, updated_at, holder_name, account_number_hmac)
            VALUES (?, 'TEST', ?, 0, 0, 'ACTIVE', UTC_TIMESTAMP(3), '가상 입금 테스트', RANDOM_BYTES(32))
            """, type, number);
        return jdbc.queryForObject("SELECT account_id FROM bank_core_db.core_account WHERE account_number=?", Long.class, number);
    }

    private CoreDepositCreateRequest request(String reference, String batch, String amount) {
        return new CoreDepositCreateRequest(prefix + reference, prefix + batch, "TEST-PG", Long.toString(fund),
            Long.toString(clearing), amount, "KRW");
    }
    private CoreDepositResponse receive(String key, CoreDepositCreateRequest request) {
        return service.receive(prefix, key, request);
    }
    private BigDecimal balance(long id) {
        return jdbc.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?", BigDecimal.class, id);
    }
    private int deposits() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit WHERE account_id=?", Integer.class, fund);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 합산 입금 한 행·두 원장·계좌 증감·미대사 상태와 같은 시각의 원자적 반영을 검증합니다.
     */
    @Test
    void postsOneAggregateWithTwoBalancedEntries() {
        // 여러 결제 금액의 합계 600만원이라는 예시다. 결제별 배분 데이터는 이번 입금 단계에서 만들지 않는다.
        var result = receive("first", request("BANK-1", "BATCH-1", "6000000"));
        assertEquals("SUCCEEDED", result.depositStatus());
        assertEquals("PENDING", result.reconciliationStatus());
        assertNull(result.manifestMessageId());
        assertEquals("0", result.paidAmount());
        assertEquals("0", result.reservedAmount());
        assertEquals("0", result.returnedAmount());
        assertEquals(new BigDecimal("6000000"), balance(fund));
        assertEquals(new BigDecimal("-6000000"), balance(clearing));
        assertEquals(1, deposits());
        var rows = jdbc.queryForList("SELECT * FROM bank_core_db.core_ledger_entry WHERE deposit_id=? ORDER BY entry_side", result.depositId());
        assertEquals(2, rows.size());
        assertEquals("CREDIT", rows.get(0).get("entry_side"));
        assertEquals(balance(fund), rows.get(0).get("balance_after"));
        assertEquals("DEBIT", rows.get(1).get("entry_side"));
        assertEquals(balance(clearing), rows.get(1).get("balance_after"));
        assertEquals(rows.get(0).get("occurred_at"), rows.get(1).get("occurred_at"));
        assertEquals(2, jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_ledger_entry l JOIN bank_core_db.core_deposit d
              ON l.deposit_id=d.deposit_id WHERE d.deposit_id=? AND l.occurred_at=d.deposited_at
            """, Integer.class, result.depositId()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 같은 요청 키와 다른 요청 키의 동일 실입금 재통지가 모두 한 번만 반영되는지 검증합니다.
     */
    @Test
    void duplicateKeyAndDuplicateBankReferenceReturnSameDeposit() {
        var request = request("same-bank", "batch", "100000");
        var first = receive("key1", request);
        assertEquals(first, receive("key1", request));
        assertEquals(first, receive("key2", request));
        assertEquals(1, deposits());
        assertEquals(new BigDecimal("100000"), balance(fund));
        // 서비스 인스턴스를 새로 만들어도 DB에 저장한 요청 키로 중복 방지가 유지된다.
        var restartedService = new CoreDepositService(new CoreDepositRepository(jdbc), dataSource);
        assertEquals(first, restartedService.receive(prefix, "key1", request));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 요청 키 재사용과 은행 거래번호의 본문 변경을 409로 차단하고 원래 잔액을 보존합니다.
     */
    @Test
    void changedBodyConflictsWithoutChangingMoney() {
        receive("key1", request("bank1", "batch", "100"));
        var byKey = assertThrows(CoreDepositException.class, () -> receive("key1", request("bank2", "batch", "200")));
        assertEquals(409, byKey.status().value());
        var byBank = assertThrows(CoreDepositException.class, () -> receive("key2", request("bank1", "batch", "200")));
        assertEquals(409, byBank.status().value());
        assertEquals(new BigDecimal("100"), balance(fund));
        assertEquals(1, deposits());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 같은 PG 배치라도 실제 은행 거래번호가 다르면 두 입금으로 보존하는지 검증합니다.
     */
    @Test
    void separateBankTransfersForSameBatchRemainSeparatePendingDeposits() {
        var first = receive("key1", request("bank1", "same-batch", "100"));
        var second = receive("key2", request("bank2", "same-batch", "100"));
        assertNotEquals(first.depositId(), second.depositId());
        assertEquals(2, deposits());
        assertEquals("PENDING", second.reconciliationStatus());
        assertEquals(new BigDecimal("200"), balance(fund));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 여러 스레드의 같은 입금 동시 요청에서도 잔액·입금·원장이 한 번만 증가하는지 검증합니다.
     */
    @Test
    void concurrentRetriesWithDifferentKeysCreditOnce() throws Exception {
        runConcurrent(true, false);
        assertEquals(1, deposits());
        assertEquals(new BigDecimal("100"), balance(fund));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE account_id IN (?, ?)", Integer.class, fund, clearing));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 서로 다른 입금을 동시에 반영할 때 잔액 갱신이 덮어써지지 않는지 검증합니다.
     */
    @Test
    void concurrentDifferentDepositsDoNotLoseBalanceUpdates() throws Exception {
        runConcurrent(false, false);
        assertEquals(8, deposits());
        assertEquals(new BigDecimal("800"), balance(fund));
        assertEquals(new BigDecimal("-800"), balance(clearing));
    }

    // 시작 신호로 요청을 겹치게 실행한다. 타임아웃을 두어 교착을 무한 대기하지 않도록 한다.
    private void runConcurrent(boolean sameBankReference, boolean sameKey) throws Exception {
        try (var executor = Executors.newFixedThreadPool(8)) {
            var start = new CountDownLatch(1);
            List<Future<CoreDepositResponse>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final int n = i;
                futures.add(executor.submit(() -> { start.await(); return receive(sameKey ? "one-shared-key" : "key" + n,
                    request(sameBankReference ? "same-bank" : "bank" + n, "batch", "100")); }));
            }
            start.countDown();
            for (var future : futures) future.get(30, TimeUnit.SECONDS);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 두 번째 원장 저장 실패 시 입금·양쪽 잔액·첫 원장·요청 키까지 롤백되는지 검증합니다.
     */
    @Test
    void ledgerFailureRollsBackEveryWriteAndAllowsRetry() {
        // 일부러 첫 원장은 저장하고 두 번째에서 실패시켜 중간 저장이 남는지 확인한다.
        var failing = new CoreDepositRepository(jdbc) {
            @Override
            public void insertLedger(long deposit, long account, String side, BigDecimal amount,
                                     BigDecimal after, LocalDateTime now) {
                if ("CREDIT".equals(side)) throw new DataAccessResourceFailureException("test-only failure");
                super.insertLedger(deposit, account, side, amount, after, now);
            }
        };
        var failingService = new CoreDepositService(failing, dataSource);
        var request = request("rollback-bank", "batch", "100");
        int requestsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit_request", Integer.class);
        assertThrows(DataAccessResourceFailureException.class, () -> failingService.receive(prefix, "rollback", request));
        assertEquals(0, deposits());
        assertEquals(requestsBefore, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit_request", Integer.class));
        assertEquals(BigDecimal.ZERO, balance(fund));
        assertEquals(BigDecimal.ZERO, balance(clearing));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE account_id IN (?, ?)", Integer.class, fund, clearing));
        receive("rollback", request); // 실패한 요청 키를 그대로 재시도하여 한 번만 성공한다.
        assertEquals(1, deposits());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 큰 금액 정밀도와 계좌 누적 잔액 범위 초과의 롤백을 검증합니다.
     */
    @Test
    void preservesDecimalPrecisionAndRejectsBalanceOverflow() {
        var result = receive("large", request("bank1", "batch", "9999999999999999999"));
        assertEquals("9999999999999999999", result.amount());
        var error = assertThrows(CoreDepositException.class, () -> receive("overflow", request("bank2", "batch", "1")));
        assertEquals(422, error.status().value());
        assertEquals(1, deposits());
        assertEquals(new BigDecimal("9999999999999999999"), balance(fund));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 금액·통화·계좌 상태·용도·누락 입력을 검사하고 실패한 입금이 저장되지 않는지 검증합니다.
     */
    @Test
    void rejectsInvalidInputAndUnusableAccounts() {
        for (String value : new String[] {"0", "-1", "1.5", "1e3", "10000000000000000000"}) {
            var error = assertThrows(CoreDepositException.class, () -> receive("invalid", request("bank", "batch", value)));
            assertEquals(400, error.status().value());
        }
        assertThrows(CoreDepositException.class, () -> receive("", request("bank", "batch", "1")));
        var wrongCurrency = new CoreDepositCreateRequest("bank", "batch", "PG", "1", "2", "1", "USD");
        assertEquals(400, assertThrows(CoreDepositException.class, () -> receive("currency", wrongCurrency)).status().value());
        jdbc.update("UPDATE bank_core_db.core_account SET status='FROZEN' WHERE account_id=?", fund);
        assertEquals(409, assertThrows(CoreDepositException.class, () -> receive("frozen", request("bank", "batch", "1"))).status().value());
        jdbc.update("UPDATE bank_core_db.core_account SET status='ACTIVE', owner_type='MERCHANT' WHERE account_id=?", fund);
        assertEquals(422, assertThrows(CoreDepositException.class, () -> receive("type", request("bank", "batch", "1"))).status().value());
        assertEquals(0, deposits());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 실제 서비스·MySQL로 HTTP 성공 형식과 미인증·권한 부족을 검증합니다.
     */
    @Test
    void httpContractAndAuthorization() throws Exception {
        String json = """
            {"bank_transaction_ref":"%sBANK","external_deposit_id":"%sBATCH","pg_id":"TEST-PG",
             "account_id":"%s","counter_account_id":"%s","amount":"100","currency":"KRW"}
            """.formatted(prefix, prefix, fund, clearing);
        mvc.perform(post("/api/core/deposits").contentType("application/json").content(json))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/core/deposits").principal(() -> prefix).contentType("application/json").content(json))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/core/deposits").header("Idempotency-Key", "http-key")
            .with(r -> { r.setUserPrincipal(() -> prefix); r.addUserRole("SIMULATED_BANK_ADAPTER"); return r; })
            .contentType("application/json").content(json))
            .andExpect(status().isOk()).andExpect(jsonPath("$.amount").value("100"))
            .andExpect(jsonPath("$.deposit_id").isString()).andExpect(jsonPath("$.manifest_message_id").doesNotExist())
            .andExpect(jsonPath("$.reconciliation_status").value("PENDING"))
            .andExpect(jsonPath("$.length()").value(15));
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: JSON 숫자 자동 변환·추가 필드·누락된 요청 키를 400으로 거절하는지 검증합니다.
     */
    @Test
    void rejectsMalformedContractAtHttpBoundary() throws Exception {
        String valid = """
            {"bank_transaction_ref":"TEST-INVALID","external_deposit_id":"BATCH","pg_id":"PG",
             "account_id":"%s","counter_account_id":"%s","amount":"100","currency":"KRW"}
            """.formatted(fund, clearing);
        for (String body : List.of(valid.replace("\"amount\":\"100\"", "\"amount\":100"),
                                   valid.replace("\"currency\":\"KRW\"", "\"currency\":\"KRW\",\"extra\":1"))) {
            mvc.perform(post("/api/core/deposits").header("Idempotency-Key", "invalid")
                .with(r -> { r.setUserPrincipal(() -> prefix); r.addUserRole("SIMULATED_BANK_ADAPTER"); return r; })
                .contentType("application/json").content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        mvc.perform(post("/api/core/deposits")
            .with(r -> { r.setUserPrincipal(() -> prefix); r.addUserRole("SIMULATED_BANK_ADAPTER"); return r; })
            .contentType("application/json").content(valid))
            .andExpect(status().isBadRequest());
        assertEquals(0, deposits());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 동일 요청 키 자체의 동시 재시도를 직렬화하여 입금 한 건만 반영하는지 검증합니다.
     */
    @Test
    void concurrentSameKeyCreditsOnce() throws Exception {
        runConcurrent(true, true);
        assertEquals(1, deposits());
        assertEquals(new BigDecimal("100"), balance(fund));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 없는 계좌와 동일한 입금·상대계정 지정 요청이 재원을 변경하지 않는지 검증합니다.
     */
    @Test
    void rejectsMissingAndIdenticalAccounts() {
        var missing = new CoreDepositCreateRequest(prefix + "missing", prefix, "PG", "0",
            Long.toString(clearing), "100", "KRW");
        assertEquals(404, assertThrows(CoreDepositException.class, () -> receive("missing", missing)).status().value());
        var same = new CoreDepositCreateRequest(prefix + "same", prefix, "PG", Long.toString(fund),
            Long.toString(fund), "100", "KRW");
        assertEquals(422, assertThrows(CoreDepositException.class, () -> receive("same", same)).status().value());
        assertEquals(0, deposits());
    }

    @Autowired CoreDepositQueryService queryService;

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 실제 입금 후 거래번호 조회의 정상·입력·권한·사용자 범위를 확인합니다.
     */
    @Test
    void looksUpOnlyAuthenticatedAdaptersOwnDeposit() throws Exception {
        var saved = receive("lookup", request("BANK", "BATCH", "6000000"));
        var api = standaloneSetup(new CoreDepositQueryController(queryService))
            .setControllerAdvice(new CoreDepositQueryExceptionHandler()).build();
        String path = "/api/core/deposits/by-reference";
        // 실제 로그인 대신 테스트 요청에만 인증 결과와 역할을 부여한다.
        java.util.function.Function<String, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder> adapter =
            actor -> org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).with(req -> {
                req.setUserPrincipal(() -> actor);
                req.addUserRole("SIMULATED_BANK_ADAPTER");
                return req;
            });
        String field = "bank_transaction_ref";
        api.perform(adapter.apply(prefix).param(field, saved.bankTransactionRef()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.deposit_id").value(saved.depositId()))
            .andExpect(jsonPath("$.amount").value("6000000"));
        api.perform(adapter.apply(prefix).param(field, prefix + "missing")).andExpect(status().isNotFound());
        api.perform(adapter.apply(prefix + "other").param(field, saved.bankTransactionRef())).andExpect(status().isNotFound());
        api.perform(adapter.apply(prefix)).andExpect(status().isBadRequest());
        for (String invalid : List.of(" ", "x".repeat(101))) {
            api.perform(adapter.apply(prefix).param(field, invalid)).andExpect(status().isBadRequest());
        }
        api.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)).andExpect(status().isUnauthorized());
        api.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).principal(() -> prefix))
            .andExpect(status().isForbidden());
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 두 계좌 잠금을 모두 얻기 전의 시각이 입금 시각으로 저장되지 않는지 확인합니다.
     */
    @Test
    void recordsTimeAfterBothAccountLocks() {
        var observed = new java.util.concurrent.atomic.AtomicReference<java.time.Instant>();
        var repository = new CoreDepositRepository(jdbc) {
            @Override
            public Optional<LockedAccount> lockAccount(long id) {
                var account = super.lockAccount(id);
                if (id == Math.max(fund, clearing)) {
                    // 잠금 획득 지연을 재현해 접수 시각과 반영 시각이 같은 밀리초가 되지 않게 한다.
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                    observed.set(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
                }
                return account;
            }
        };
        var saved = new CoreDepositService(repository, dataSource)
            .receive(prefix, "timing", request("BANK", "BATCH", "100"));
        assertFalse(java.time.Instant.parse(saved.depositedAt()).isBefore(observed.get()));
    }
}
