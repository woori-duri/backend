/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 실제 MySQL 계좌 상세·목록 조회의 명세·권한·오류 처리와 데이터 변경 방지를 검증합니다.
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
import com.woori.wooriduri.corebank.controller.CoreAccountQueryController;
import com.woori.wooriduri.corebank.controller.CoreAccountQueryExceptionHandler;
import com.woori.wooriduri.corebank.repository.CoreAccountQueryRepository;
import com.woori.wooriduri.corebank.service.CoreAccountQueryService;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

// 애플리케이션 설정과 실제 DB 연결을 사용한다. SQL을 가짜 결과로 바꾸는 테스트가 아니다.
@SpringBootTest
@Transactional // 테스트 데이터는 각 테스트 종료 시 롤백한다. 기존 데이터는 삭제하지 않는다.
class CoreAccountQueryTest {
    @Autowired CoreAccountQueryService service;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;
    MockMvc mvc;
    String accountId;

    // 각 테스트를 실행하기 전에 별도 가상 계좌를 준비한다. 다른 테스트의 데이터에 의존하지 않는다.
    @BeforeEach
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 롤백 가능한 가상 계좌를 준비하고 실제 조회 서비스에 HTTP 테스트를 연결합니다.
     */
    void setUp() {
        // MockMvc는 실제 포트를 열지 않고 컨트롤러의 HTTP 처리를 테스트하는 도구다.
        // 여기 연결하는 service와 Repository는 실제 Spring 객체이며 MySQL을 조회한다.
        mvc = standaloneSetup(new CoreAccountQueryController(service))
            .setControllerAdvice(new CoreAccountQueryExceptionHandler()).build();
        String number = "SIM-TEST-" + UUID.randomUUID();
        // 실제 계좌나 개인정보가 아닌 테스트 전용 가상 데이터를 사용한다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_account
            (owner_type, owner_ref, account_number, balance, held_balance, status, updated_at, holder_name, account_number_hmac)
            VALUES ('FUND', 'TEST', ?, 9007199254740993123, 123, 'ACTIVE',
                    '2026-11-26 01:02:03.456', '테스트 전용 예금주', RANDOM_BYTES(32))
            """, number);
        accountId = jdbc.queryForObject("SELECT account_id FROM bank_core_db.core_account WHERE account_number = ?",
            String.class, number);
    }

    // 인증은 테스트용 Servlet 컨텍스트에만 설정한다. 실행 서버에는 인증 우회를 추가하지 않는다.
    // 조회 성공을 테스트하기 위한 요청 객체를 만든다. 인증 구현 자체를 검증하는 메서드는 아니다.
    private MockHttpServletRequestBuilder operator(String id) {
        return get("/api/core/accounts/{id}", id).with(request -> {
            request.setUserPrincipal(() -> "test-operator");
            request.addUserRole("BANK_OPERATOR");
            return request;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 계좌번호 마스킹, 문자열 금액, UTC 시간, 잔액 불변을 검증합니다.
     */
    @Test
    void returnsContractWithoutChangingBalance() throws Exception {
        // perform: 요청 실행 / andExpect: 상태 코드와 응답 필드가 기대한 결과인지 검사.
        // jsonPath의 $.balance는 응답 JSON의 balance 필드를 뜻한다.
        mvc.perform(operator(accountId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.account_id").value(accountId))
            .andExpect(jsonPath("$.balance").value("9007199254740993123"))
            .andExpect(jsonPath("$.held_balance").value("123"))
            .andExpect(jsonPath("$.updated_at").value("2026-11-26T01:02:03.456Z"))
            .andExpect(jsonPath("$.holder_name").value("테스트 전용 예금주"))
            .andExpect(jsonPath("$.owner_type").value("FUND"))
            .andExpect(jsonPath("$.owner_ref").value("TEST"))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.account_number").value("********"))
            .andExpect(jsonPath("$.length()").value(9));
        assertEquals("9007199254740993123", jdbc.queryForObject(
            "SELECT balance FROM bank_core_db.core_account WHERE account_id = ?", String.class, accountId));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 검증되지 않은 토큰으로 계좌 정보를 조회할 수 없음을 검증합니다.
     */
    void anonymousRequestIsUnauthorizedEvenWithUnverifiedBearer() throws Exception {
        mvc.perform(get("/api/core/accounts/{id}", accountId).header("Authorization", "Bearer fake-test-token"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 은행 운영자 역할이 없는 사용자의 조회를 차단하는지 검증합니다.
     */
    void authenticatedUserWithoutRoleIsForbidden() throws Exception {
        mvc.perform(get("/api/core/accounts/{id}", accountId).principal(() -> "other-test-user"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 존재하지 않는 계좌 조회의 404 응답을 검증합니다.
     */
    void missingAccountIsNotFound() throws Exception {
        mvc.perform(operator("0")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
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
     * 날짜: 2026-11-26
     * 기능: DB 실패 응답이 내부 오류 정보를 노출하지 않는지 검증합니다.
     */
    void databaseFailureDoesNotExposeInternalDetails() throws Exception {
        // DB 장애는 실제 DB를 중지하지 않고 mock(테스트 대역)으로 고의 재현한다.
        // 이 테스트만 가짜 Repository를 사용하며 다른 정상 조회 테스트는 실제 DB를 사용한다.
        var repository = mock(CoreAccountQueryRepository.class);
        when(repository.findById(1L)).thenThrow(new DataAccessResourceFailureException("private-database-detail"));
        var failingMvc = standaloneSetup(new CoreAccountQueryController(new CoreAccountQueryService(repository)))
            .setControllerAdvice(new CoreAccountQueryExceptionHandler()).build();
        failingMvc.perform(operator("1")).andExpect(status().isInternalServerError())
            .andExpect(content().json("{\"code\":\"INTERNAL_ERROR\",\"message\":\"계좌 조회 중 오류가 발생했습니다.\"}"));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 계좌 목록이 종류로 걸러지고 계좌번호를 가리며 종류별 합계를 함께 주는지 확인합니다.
     */
    @Test
    void listsAccountsByTypeWithMaskedNumberAndSummary() throws Exception {
        long funds = jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_account WHERE owner_type='FUND'", Long.class);
        mvc.perform(get("/api/core/accounts").param("owner_type", "FUND").param("size", "100").with(request -> {
                request.setUserPrincipal(() -> "operator-test-user");
                request.addUserRole("BANK_OPERATOR");
                return request;
            }))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(funds))
            .andExpect(jsonPath("$.items[?(@.account_id == '%s')].holder_name", accountId).value("테스트 전용 예금주"))
            .andExpect(jsonPath("$.items[*].owner_type", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("FUND"))))
            .andExpect(jsonPath("$.items[*].account_number", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("********"))))
            .andExpect(jsonPath("$.summary[?(@.owner_type == 'FUND')].accounts").value((int) funds));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 계좌 목록도 로그인·운영자 권한이 없으면 막히고, 잘못된 종류·페이지는 400인지 확인합니다.
     */
    @Test
    void accountListRequiresOperatorAndValidParams() throws Exception {
        mvc.perform(get("/api/core/accounts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/core/accounts").principal(() -> "other-test-user")).andExpect(status().isForbidden());
        for (String[] bad : new String[][]{{"owner_type", "fund;"}, {"size", "0"}, {"size", "101"}, {"page", "-1"}}) {
            mvc.perform(get("/api/core/accounts").param(bad[0], bad[1]).with(request -> {
                    request.setUserPrincipal(() -> "operator-test-user");
                    request.addUserRole("BANK_OPERATOR");
                    return request;
                }))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }
}
