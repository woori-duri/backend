/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 권한 규칙을 켠 실제 서버 설정에서 로그인 쿠키에 따라 요청이 허용·401·403으로 나뉘는지 검증하고, 만든 테스트 계정은 끝나면 지웁니다.
 */
package com.woori.wooriduri.login.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

// 실제 bank DB를 사용합니다. bank JdbcTemplate은 테스트 트랜잭션 롤백 대상이 아니어서 만든 계정을 직접 지웁니다.
// 막히는 요청은 컨트롤러에 닿지 않아 데이터를 바꾸지 않습니다.
@SpringBootTest(properties = "app.auth.enforce=true")
class RoleAccessIntegrationTest {
    @Autowired WebApplicationContext context;
    @Autowired AuthCookieFilter filter;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    MockMvc mvc;
    final String password = UUID.randomUUID().toString();
    final List<String> createdUsernames = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(context).addFilters(filter).build();
    }

    @AfterEach
    void removeTestAccounts() {
        for (String username : createdUsernames)
            bank.update("DELETE FROM bank_settlement_db.user_account WHERE username = ?", username);
    }

    private Cookie loginAs(String role) throws Exception {
        String username = "test-" + role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 6);
        bank.update("INSERT INTO bank_settlement_db.user_account (username,password_hash,role,is_active,created_at) "
                + "VALUES (?, ?, ?, 1, UTC_TIMESTAMP(3))", username, new BCryptPasswordEncoder(4).encode(password), role);
        createdUsernames.add(username);
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(AuthCookieFilter.COOKIE_NAME);
    }

    @Test
    void 로그인하지_않으면_401() throws Exception {
        mvc.perform(get("/api/demo/progress")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void 정산_담당은_정산_운영을_쓰고_템플릿_승인은_403() throws Exception {
        Cookie operator = loginAs("BANK_OPERATOR");
        mvc.perform(get("/api/demo/progress").cookie(operator)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/industry-templates/999999/approve").cookie(operator)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void 승인_담당은_정산_운영_버튼을_누를_수_없다() throws Exception {
        Cookie approver = loginAs("BANK_APPROVER");
        mvc.perform(post("/api/demo/payout").cookie(approver).contentType("application/json")
                        .content("{\"date\":\"2026-12-01\"}"))
                .andExpect(status().isForbidden());
        // 업종 템플릿 목록은 regist 쪽 기존 500 오류가 있어 같은 승인 담당 권한인 플랫폼 템플릿 목록으로 확인합니다.
        mvc.perform(get("/api/v1/platform-registration/templates").cookie(approver)).andExpect(status().isOk());
    }
}
