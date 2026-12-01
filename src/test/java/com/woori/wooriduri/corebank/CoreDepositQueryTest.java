/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 실제 MySQL 입금 조회의 명세·권한·오류 처리와 데이터 변경 방지를 검증합니다.
 */
package com.woori.wooriduri.corebank;

// 담당자: 최종관 / 날짜: 2026-12-01
// 테스트용 계좌는 최종 스키마의 필수 검색값에 서로 다른 임의 바이트를 넣는다.

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.corebank.controller.CoreDepositQueryController;
import com.woori.wooriduri.corebank.controller.CoreDepositQueryExceptionHandler;
import com.woori.wooriduri.corebank.repository.CoreDepositQueryRepository;
import com.woori.wooriduri.corebank.repository.CoreDepositAllocationRepository;
import com.woori.wooriduri.corebank.service.CoreDepositQueryService;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

// 애플리케이션 설정과 실제 DB 연결을 사용한다. SQL을 가짜 결과로 바꾸는 테스트가 아니다.
@SpringBootTest
@Transactional // 테스트 데이터는 각 테스트 종료 시 롤백한다. 기존 데이터는 삭제하지 않는다.
class CoreDepositQueryTest {
    @Autowired CoreDepositQueryService service;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;
    MockMvc mvc;
    String accountId;

    // 각 테스트를 실행하기 전에 별도 가상 입금를 준비한다. 다른 테스트의 데이터에 의존하지 않는다.
    @BeforeEach
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 롤백 가능한 가상 입금를 준비하고 실제 조회 서비스에 HTTP 테스트를 연결합니다.
     */
    void setUp() {
        // MockMvc는 실제 포트를 열지 않고 컨트롤러의 HTTP 처리를 테스트하는 도구다.
        // 여기 연결하는 service와 Repository는 실제 Spring 객체이며 MySQL을 조회한다.
        mvc = standaloneSetup(new CoreDepositQueryController(service))
            .setControllerAdvice(new CoreDepositQueryExceptionHandler()).build();
        // 이번 테스트만의 계좌·입금 행을 만들며 테스트 종료 시 전부 롤백한다.
        String number = "SIM-TEST-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bank_core_db.core_account
            (owner_type, owner_ref, account_number, balance, held_balance, status, updated_at, holder_name, account_number_hmac)
            VALUES ('FUND', 'TEST', ?, 0, 0, 'ACTIVE', UTC_TIMESTAMP(3), '조회 테스트', RANDOM_BYTES(32))
            """, number);
        String fund = jdbc.queryForObject("SELECT account_id FROM bank_core_db.core_account WHERE account_number=?", String.class, number);
        jdbc.update("""
            INSERT INTO bank_core_db.core_account
            (owner_type, owner_ref, account_number, balance, held_balance, status, updated_at, holder_name, account_number_hmac)
            VALUES ('EXTERNAL_CLEARING', 'TEST', ?, 0, 0, 'ACTIVE', UTC_TIMESTAMP(3), '조회 상대계정', RANDOM_BYTES(32))
            """, number + "-C");
        String counter = jdbc.queryForObject("SELECT account_id FROM bank_core_db.core_account WHERE account_number=?", String.class, number + "-C");
        jdbc.update("""
            INSERT INTO bank_core_db.core_deposit
            (external_deposit_id, pg_id, account_id, counter_account_id, amount, payload_hash,
             deposit_status, reserved_amount, paid_amount, returned_amount, deposited_at,
             bank_transaction_ref, reconciliation_status)
            VALUES (?, 'TEST-PG', ?, ?, 9007199254740993123, ?, 'SUCCEEDED', 0, 0, 0,
                    '2026-11-29 01:02:03.456', ?, 'PENDING')
            """, number, fund, counter, "a".repeat(64), number);
        accountId = jdbc.queryForObject("SELECT deposit_id FROM bank_core_db.core_deposit WHERE bank_transaction_ref=?", String.class, number);
    }

    // 인증은 테스트용 Servlet 컨텍스트에만 설정한다. 실행 서버에는 인증 우회를 추가하지 않는다.
    // 조회 성공을 테스트하기 위한 요청 객체를 만든다. 인증 구현 자체를 검증하는 메서드는 아니다.
    private MockHttpServletRequestBuilder operator(String id) {
        return get("/api/core/deposits/{id}", id).with(request -> {
            request.setUserPrincipal(() -> "test-operator");
            request.addUserRole("BANK_OPERATOR");
            return request;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 실제 DB 조회값의 문자열 금액·UTC 시간과 조회 전후 잔액 불변을 검증합니다.
     */
    @Test
    void returnsContractWithoutChangingBalance() throws Exception {
        // perform: 요청 실행 / andExpect: 상태 코드와 응답 필드가 기대한 결과인지 검사.
        // jsonPath의 $.amount는 응답 JSON의 amount 필드를 뜻한다.
        var before = jdbc.queryForMap("SELECT * FROM bank_core_db.core_deposit WHERE deposit_id=?", accountId);
        var balances = jdbc.queryForList("SELECT account_id, balance, held_balance FROM bank_core_db.core_account WHERE account_id IN (?, ?)", before.get("account_id"), before.get("counter_account_id"));
        Long ledgerCount = jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE deposit_id=?", Long.class, accountId);
        mvc.perform(operator(accountId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.deposit_id").value(accountId))
            .andExpect(jsonPath("$.amount").value("9007199254740993123"))
            .andExpect(jsonPath("$.deposited_at").value("2026-11-29T01:02:03.456Z"))
            .andExpect(jsonPath("$.deposit_status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.reconciliation_status").value("PENDING"))
            .andExpect(jsonPath("$.reserved_amount").value("0"))
            .andExpect(jsonPath("$.paid_amount").value("0"))
            .andExpect(jsonPath("$.returned_amount").value("0"))
            .andExpect(jsonPath("$.manifest_message_id").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.length()").value(15));
        assertEquals(before, jdbc.queryForMap("SELECT * FROM bank_core_db.core_deposit WHERE deposit_id=?", accountId));
        assertEquals(balances, jdbc.queryForList("SELECT account_id, balance, held_balance FROM bank_core_db.core_account WHERE account_id IN (?, ?)", before.get("account_id"), before.get("counter_account_id")));
        assertEquals(ledgerCount, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE deposit_id=?", Long.class, accountId));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 시각이 없는 행도 null 필드를 유지하여 응답하는지 확인합니다.
     */
    @Test
    void returnsNullableTimestamp() throws Exception {
        jdbc.update("UPDATE bank_core_db.core_deposit SET deposited_at=NULL, deposit_status='PENDING' WHERE deposit_id=?", accountId);
        mvc.perform(operator(accountId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.deposited_at").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.length()").value(15));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 검증되지 않은 토큰으로 입금 정보를 조회할 수 없음을 검증합니다.
     */
    void anonymousRequestIsUnauthorizedEvenWithUnverifiedBearer() throws Exception {
        mvc.perform(get("/api/core/deposits/{id}", accountId).header("Authorization", "Bearer fake-test-token"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 은행 운영자 역할이 없는 사용자의 조회를 차단하는지 검증합니다.
     */
    void authenticatedUserWithoutRoleIsForbidden() throws Exception {
        mvc.perform(get("/api/core/deposits/{id}", accountId).principal(() -> "other-test-user"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 존재하지 않는 입금 조회의 404 응답을 검증합니다.
     */
    void missingAccountIsNotFound() throws Exception {
        mvc.perform(operator("0")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 숫자가 아니거나 BIGINT 범위를 벗어난 ID의 400 응답을 검증합니다.
     */
    void invalidIdsAreBadRequests() throws Exception {
        for (String id : new String[] {"abc", "-1", "1.2", "9223372036854775808", "1 OR 1=1"}) {
            mvc.perform(operator(id)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: DB 실패 응답이 내부 오류 정보를 노출하지 않는지 검증합니다.
     */
    void databaseFailureDoesNotExposeInternalDetails() throws Exception {
        // DB 장애는 실제 DB를 중지하지 않고 mock(테스트 대역)으로 고의 재현한다.
        // 이 테스트만 가짜 Repository를 사용하며 다른 정상 조회 테스트는 실제 DB를 사용한다.
        var repository = mock(CoreDepositQueryRepository.class);
        when(repository.findById(1L)).thenThrow(new DataAccessResourceFailureException("private-database-detail"));
        var failingMvc = standaloneSetup(new CoreDepositQueryController(new CoreDepositQueryService(repository, mock(CoreDepositAllocationRepository.class))))
            .setControllerAdvice(new CoreDepositQueryExceptionHandler()).build();
        failingMvc.perform(operator("1")).andExpect(status().isInternalServerError())
            .andExpect(content().json("{\"code\":\"INTERNAL_ERROR\",\"message\":\"입금 조회 중 오류가 발생했습니다.\"}"));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 대사 대기 입금은 존재해도 귀속 결제가 없으면 빈 목록으로 응답하는지 확인합니다.
     */
    @Test
    void pendingDepositHasNoAllocations() throws Exception {
        mvc.perform(allocationOperator(accountId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.deposit_id").value(accountId))
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.data_as_of").value(org.hamcrest.Matchers.endsWith("Z")));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 같은 입금에 연결된 결제만 조회하고 해당 결제의 반환액만 차감하는지 확인합니다.
     */
    @Test
    void showsMoneyAssignedToEachPayment() throws Exception {
        // 외부 수신과 대사가 끝나 귀속이 저장된 상태를 테스트용 DB 행으로 준비한다.
        // 이 테스트에서 만든 행은 모두 롤백된다.
        var source = "TEST-ALLOC-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', 'PG', 'TEST-PG', 'PAYMENT', ?, JSON_OBJECT(), ?, 'PROCESSED', UTC_TIMESTAMP(3))
            """, source, "a".repeat(64));
        Long messageId = insertedId();
        long first = addPayment(messageId, source + "-A", accountId, 75000);
        long second = addPayment(messageId, source + "-B", accountId, 125000);
        addPayment(messageId, source + "-C", null, 300000);

        jdbc.update("UPDATE bank_core_db.core_deposit SET reconciliation_status='MATCHED', amount=200000 WHERE deposit_id=?", accountId);
        addPayoutHistory(messageId, source, first);
        // 두 번째 결제만 반환 완료로 저장한다. 첫 번째 결제의 남은 금액에는 영향이 없어야 한다.
        jdbc.update("""
            INSERT INTO bank_settlement_db.settlement_refund
                (payment_record_id, amount, status, requested_at, updated_at)
            VALUES (?, 125000, 'BANK_RETURNED', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
            """, second);
        jdbc.update("""
            INSERT INTO bank_core_db.core_refund
                (refund_id, deposit_id, from_account_id, to_account_id, amount, payload_hash,
                 status, requested_at, completed_at, payment_record_id)
            SELECT ?, deposit_id, account_id, counter_account_id, 125000, ?, 'SUCCEEDED',
                   UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), ?
            FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, insertedId(), "b".repeat(64), second, accountId);
        jdbc.update("UPDATE bank_core_db.core_deposit SET reserved_amount=20000, paid_amount=30000, returned_amount=125000 WHERE deposit_id=?", accountId);

        mvc.perform(allocationOperator(accountId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].length()").value(9))
            .andExpect(jsonPath("$.items[0].payment_record_id").value(Long.toString(first)))
            .andExpect(jsonPath("$.items[0].platform_code").value("TEST-PLATFORM"))
            .andExpect(jsonPath("$.items[0].allocated_amount").value("75000"))
            .andExpect(jsonPath("$.items[0].reserved_amount").value("20000"))
            .andExpect(jsonPath("$.items[0].paid_amount").value("30000"))
            .andExpect(jsonPath("$.items[0].available_amount").value("25000"))
            .andExpect(jsonPath("$.items[1].payment_record_id").value(Long.toString(second)))
            .andExpect(jsonPath("$.items[1].returned_amount").value("125000"))
            .andExpect(jsonPath("$.items[1].available_amount").value("0"));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 귀속 조회 주소의 인증·운영자 권한·입금 ID 검사를 확인합니다.
     */
    @Test
    void checksAllocationAccessAndId() throws Exception {
        var path = "/api/core/deposits/{id}/allocations";
        mvc.perform(get(path, accountId)).andExpect(status().isUnauthorized());
        mvc.perform(get(path, accountId).principal(() -> "test"))
            .andExpect(status().isForbidden());
        mvc.perform(allocationOperator("abc")).andExpect(status().isBadRequest());
        mvc.perform(allocationOperator("0")).andExpect(status().isNotFound());
    }

    // 테스트에서만 요청에 사용자와 역할을 넣는다.
    private MockHttpServletRequestBuilder allocationOperator(String id) {
        return get("/api/core/deposits/{id}/allocations", id).with(request -> {
            request.setUserPrincipal(() -> "test-operator");
            request.addUserRole("BANK_OPERATOR");
            return request;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 한 결제의 조회용 가상 데이터를 준비합니다.
     */
    private long addPayment(long messageId, String paymentId, String depositId, int amount) {
        // 입금에 연결하지 않은 결제도 함께 준비해 다른 결제가 응답에 섞이지 않는지 확인한다.
        jdbc.update("""
            INSERT INTO bank_interface_db.interface_pg_payment
                (source_message_id, pg_id, payment_id, platform_id, order_id, pg_merchant_id,
                 amount_krw, pg_fee_krw, currency, payment_status, approved_at, source_revision,
                 deposit_id, allocated_amount)
            VALUES (?, 'TEST-PG', ?, 'TEST-PLATFORM', ?, 'TEST-MID', ?, 0, 'KRW', 'APPROVED',
                    UTC_TIMESTAMP(3), 1, ?, ?)
            """, messageId, paymentId, paymentId, amount, depositId, depositId == null ? null : amount);
        return insertedId();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 한 결제에 예약과 완료가 함께 있는 정산·계정계 테스트 기록을 준비합니다.
     */
    private void addPayoutHistory(long messageId, String source, long paymentId) {
        // 실제 외래키를 따라 주문, 거래 대사, 정산 항목, 지급 지시 순으로 연결한다.
        jdbc.update("INSERT INTO bank_settlement_db.industry (industry_code, industry_name) VALUES (?, '테스트 업종')", UUID.randomUUID().toString().replace("-", ""));
        jdbc.update("""
            INSERT INTO bank_settlement_db.platform (platform_code, platform_name, industry_id, status, created_at)
            VALUES (?, '테스트 플랫폼', ?, 'DRAFT', UTC_TIMESTAMP(3))
            """, source, insertedId());
        long platformId = insertedId();
        jdbc.update("""
            INSERT INTO bank_settlement_db.settlement_account
                (owner_type, bank_code, bank_name, account_number, account_holder, status, created_at, platform_id)
            VALUES ('PLATFORM', 'TEST', '모의 은행', 'TEST', '테스트', 'ACTIVE', UTC_TIMESTAMP(3), ?)
            """, platformId);
        long settlementAccount = insertedId();
        jdbc.update("""
            INSERT INTO bank_settlement_db.settlement_request
                (message_id, platform_id, external_request_id, received_at, status)
            VALUES (?, ?, ?, UTC_TIMESTAMP(3), 'PROCESSING')
            """, messageId, platformId, source);
        long requestId = insertedId();
        jdbc.update("""
            INSERT INTO bank_interface_db.interface_platform_order
                (source_message_id, platform_id, order_id, merchant_id, pg_id, pg_payment_id,
                 order_amount_krw, canceled_amount_krw, currency, order_status, contract_snapshot,
                 account_snapshot, source_revision, ordered_at)
            VALUES (?, 'TEST-PLATFORM', ?, 'TEST-MERCHANT', 'TEST-PG', ?, 75000, 0, 'KRW',
                    'COMPLETED', JSON_OBJECT(), JSON_OBJECT(), 1, UTC_TIMESTAMP(3))
            """, messageId, source + "-A", source + "-A");
        jdbc.update("""
            INSERT INTO bank_settlement_db.trade_reconciliations
                (platform_order_id, pg_payment_id, trade_status, input_snapshot, checked_at)
            VALUES (?, ?, 'PENDING', JSON_OBJECT(), UTC_TIMESTAMP(3))
            """, insertedId(), paymentId);
        jdbc.update("""
            INSERT INTO bank_settlement_db.seller_settlement_items
                (trade_reconciliation_id, eligibility_status, calculation_status, input_snapshot, checked_at, request_id)
            VALUES (?, 'PENDING', 'PENDING', JSON_OBJECT(), UTC_TIMESTAMP(3), ?)
            """, insertedId(), requestId);
        long sellerItemId = insertedId();
        // 한 결제에서 2만 원은 예약 중이고 3만 원은 성공한 이체로 기록한다.
        jdbc.update("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, reserved_amount, created_at)
            SELECT ?, deposit_id, ?, account_id, counter_account_id,
                   'MERCHANT', 20000, UTC_TIMESTAMP(3), 'RESERVED', 20000, UTC_TIMESTAMP(3)
            FROM bank_core_db.core_deposit WHERE deposit_id=?
            """, sellerItemId, settlementAccount, accountId);
        jdbc.update("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
                (seller_settlement_item_id, deposit_id, settlement_account_id, from_account_id, to_account_id,
                 recipient_type, amount, scheduled_at, status, created_at)
            SELECT ?, deposit_id, ?, account_id, counter_account_id,
                   'PLATFORM', 30000, UTC_TIMESTAMP(3), 'PAID', UTC_TIMESTAMP(3)
            FROM bank_core_db.core_deposit WHERE deposit_id=?
            """, sellerItemId, settlementAccount, accountId);
        jdbc.update("""
            INSERT INTO bank_core_db.core_transfer
                (payout_id, deposit_id, from_account_id, to_account_id, amount, payload_hash,
                 status, requested_at, completed_at)
            SELECT payout_id, deposit_id, from_account_id, to_account_id, amount, ?,
                   'SUCCEEDED', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)
            FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id=?
            """, "c".repeat(64), insertedId());
    }

    // 테스트 트랜잭션이 고정한 연결에서 방금 추가한 행의 ID를 가져온다.
    private long insertedId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
