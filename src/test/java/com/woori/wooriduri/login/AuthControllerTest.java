/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 실제 은행 DB 계정으로 로그인·로그아웃·내 정보 조회와 쿠키 보안, 역할 권한, 위조·만료 토큰 거절을 검증합니다.
 */
package com.woori.wooriduri.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.login.controller.AuthController;
import com.woori.wooriduri.login.entity.UserAccount;
import com.woori.wooriduri.login.security.AuthCookieFilter;
import com.woori.wooriduri.login.security.LoginPrincipal;
import com.woori.wooriduri.login.security.LoginRole;
import com.woori.wooriduri.login.service.AuthService;
import com.woori.wooriduri.login.service.AuthTokenService;
import com.woori.wooriduri.login.service.AuthTokenServiceTestAccess;

// 실제 bank DB를 사용합니다. 테스트 계정은 테스트가 끝나면 롤백되고 기존 계정은 건드리지 않습니다.
@SpringBootTest
@Transactional
class AuthControllerTest {
    @Autowired AuthService auth;
    @Autowired AuthTokenService tokens;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    MockMvc mvc;
    // 실제 계정 비밀번호가 아니라 테스트마다 새로 만드는 임의 값입니다.
    final String password = UUID.randomUUID().toString();
    String bankUser;
    String platformUser;

    @BeforeEach
    void setUp() {
        mvc = standaloneSetup(new AuthController(auth, true)).addFilters(new AuthCookieFilter(tokens)).build();
        String hash = new BCryptPasswordEncoder(4).encode(password);
        bankUser = "test-op-" + UUID.randomUUID().toString().substring(0, 8);
        platformUser = "test-pf-" + UUID.randomUUID().toString().substring(0, 8);
        bank.update("INSERT INTO bank_settlement_db.user_account (username,password_hash,role,is_active,created_at) "
                + "VALUES (?, ?, 'BANK_OPERATOR', 1, UTC_TIMESTAMP(3))", bankUser, hash);
        bank.update("INSERT INTO bank_settlement_db.user_account (username,password_hash,role,is_active,created_at,platform_id) "
                + "SELECT ?, ?, 'PLATFORM', 1, UTC_TIMESTAMP(3), MIN(platform_id) FROM bank_settlement_db.platform",
                platformUser, hash);
    }

    private String body(String username, String pw) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + pw + "\"}";
    }

    private Cookie login(String username) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json").content(body(username, password)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(AuthCookieFilter.COOKIE_NAME);
    }

    @Test
    void 로그인하면_HttpOnly_쿠키와_사용자_정보를_준다() throws Exception {
        var res = mvc.perform(post("/api/auth/login").contentType("application/json").content(body(bankUser, password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(bankUser))
                .andExpect(jsonPath("$.role").value("BANK_OPERATOR"))
                .andExpect(jsonPath("$.password_hash").doesNotExist())
                .andReturn().getResponse();
        String setCookie = res.getHeader("Set-Cookie");
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("SameSite=Strict"));
        assertTrue(setCookie.contains("Secure"));
        assertTrue(setCookie.contains("Max-Age=28800"));
        assertFalse(res.getContentAsString().contains(password));
    }

    @Test
    void 로그인_쿠키로_내_정보를_조회한다() throws Exception {
        mvc.perform(get("/api/auth/me").cookie(login(platformUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(platformUser))
                .andExpect(jsonPath("$.role").value("PLATFORM"))
                .andExpect(jsonPath("$.platformId").isNumber())
                .andExpect(jsonPath("$.platformName").isString());
    }

    @Test
    void 틀린_비밀번호와_없는_아이디는_같은_오류를_준다() throws Exception {
        var wrong = mvc.perform(post("/api/auth/login").contentType("application/json").content(body(bankUser, "wrong-" + password)))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn().getResponse().getContentAsString();
        var unknown = mvc.perform(post("/api/auth/login").contentType("application/json").content(body("no-" + bankUser, password)))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertEquals(wrong, unknown);
    }

    @Test
    void 비활성_계정은_로그인할_수_없고_기존_쿠키도_거절된다() throws Exception {
        Cookie cookie = login(bankUser);
        bank.update("UPDATE bank_settlement_db.user_account SET is_active=0 WHERE username=?", bankUser);
        mvc.perform(post("/api/auth/login").contentType("application/json").content(body(bankUser, password)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
        mvc.perform(get("/api/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
    }

    @Test
    void 쿠키가_없거나_위조됐으면_401() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        String token = login(bankUser).getValue();
        // 서명 부분의 글자를 바꾼 토큰
        String forged = token.substring(0, token.length() - 2) + (token.endsWith("AA") ? "BB" : "AA");
        mvc.perform(get("/api/auth/me").cookie(new Cookie(AuthCookieFilter.COOKIE_NAME, forged)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(new Cookie(AuthCookieFilter.COOKIE_NAME, "not-a-token")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 다른_키로_서명했거나_만료된_토큰은_거절한다() {
        var account = new UserAccount(1, "x", "", "SUPER_ADMIN", true, 1L, null, 1L, null);
        String otherKey = AuthTokenServiceTestAccess.create("another-secret-key-for-test-only-32bytes!", Clock.systemUTC()).issue(account);
        assertTrue(tokens.verify(otherKey).isEmpty());
        var past = AuthTokenServiceTestAccess.create("same-secret-key-for-expiry-test-32bytes!!",
                Clock.fixed(Instant.now().minusSeconds(9 * 3600), ZoneOffset.UTC));
        var now = AuthTokenServiceTestAccess.create("same-secret-key-for-expiry-test-32bytes!!", Clock.systemUTC());
        assertTrue(now.verify(past.issue(account)).isEmpty());
        assertTrue(now.verify(now.issue(account)).isPresent());
    }

    @Test
    void 로그아웃하면_쿠키를_지운다() throws Exception {
        String setCookie = mvc.perform(post("/api/auth/logout")).andExpect(status().isNoContent())
                .andReturn().getResponse().getHeader("Set-Cookie");
        assertTrue(setCookie.startsWith(AuthCookieFilter.COOKIE_NAME + "=;"));
        assertTrue(setCookie.contains("Max-Age=0"));
    }

    @Test
    void SUPER_ADMIN은_5개_업무_권한을_모두_갖고_내부_시스템_권한은_없다() {
        var admin = new LoginPrincipal(1, "a", LoginRole.SUPER_ADMIN, 1L, 1L);
        for (String role : new String[] {"BANK_REGISTRAR", "BANK_APPROVER", "BANK_OPERATOR", "PLATFORM", "MERCHANT"}) {
            assertTrue(admin.hasRole(role), role);
        }
        assertFalse(admin.hasRole("SETTLEMENT_INTERNAL"));
        assertFalse(admin.hasRole("SIMULATED_BANK_ADAPTER"));
        var approver = new LoginPrincipal(2, "b", LoginRole.BANK_APPROVER, null, null);
        assertTrue(approver.hasRole("BANK_APPROVER"));
        assertFalse(approver.hasRole("BANK_OPERATOR"));
    }
}
