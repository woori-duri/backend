/**
 * 담당자: 김다윤
 * 날짜: 2026-12-06
 * 기능: DB 없이 CORS 사전 요청과 인증 실패 응답의 헤더 및 미허용 출처 차단을 검증합니다.
 */
package com.woori.wooriduri.login.security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiCorsConfigTest {
    private final ApiCorsConfig config = new ApiCorsConfig();
    private static final String ORIGINS = "http://localhost:8443,https://wooriduri.site";

    @Test
    void allowedLoginPreflightDoesNotReachAuthentication() throws Exception {
        for (String origin : ORIGINS.split(",")) {
            var request = request("OPTIONS", origin);
            request.addHeader("Access-Control-Request-Method", "POST");
            request.addHeader("Access-Control-Request-Headers", "content-type");
            var response = new MockHttpServletResponse();
            var registration = config.apiCorsFilter(ORIGINS);
            assertEquals(Ordered.HIGHEST_PRECEDENCE, registration.getOrder());
            registration.getFilter().doFilter(request, response, (req, res) -> fail("Preflight reached authentication"));
            assertEquals(200, response.getStatus());
            assertEquals(origin, response.getHeader("Access-Control-Allow-Origin"));
            assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
        }
    }

    @Test
    void unauthorizedAndForbiddenResponsesKeepCorsHeaders() throws Exception {
        for (int status : new int[] {401, 403}) {
            var response = new MockHttpServletResponse();
            config.apiCorsFilter(ORIGINS).getFilter().doFilter(request("GET", "https://wooriduri.site"),
                    response, (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(status));
            assertEquals(status, response.getStatus());
            assertEquals("https://wooriduri.site", response.getHeader("Access-Control-Allow-Origin"));
            assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
        }
    }

    @Test
    void untrustedOriginIsRejectedBeforeAuthentication() throws Exception {
        var response = new MockHttpServletResponse();
        config.apiCorsFilter(ORIGINS).getFilter().doFilter(request("GET", "https://untrusted.example"),
                response, (req, res) -> fail("Untrusted origin reached authentication"));
        assertEquals(403, response.getStatus());
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
    }

    @Test
    void wildcardCannotBeCombinedWithCredentials() {
        assertThrows(IllegalArgumentException.class, () -> config.apiCorsFilter("*"));
    }

    private MockHttpServletRequest request(String method, String origin) {
        var request = new MockHttpServletRequest(method, "/api/auth/login");
        request.addHeader("Origin", origin);
        return request;
    }
}
