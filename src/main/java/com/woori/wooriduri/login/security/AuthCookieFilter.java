/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 요청의 로그인 쿠키를 검증해, 컨트롤러가 getUserPrincipal()과 isUserInRole()로 요청자를 확인할 수 있게 합니다.
 */
package com.woori.wooriduri.login.security;

import java.io.IOException;
import java.security.Principal;
import java.util.Arrays;
import java.util.Optional;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import com.woori.wooriduri.login.service.AuthTokenService;

@Component
public class AuthCookieFilter extends OncePerRequestFilter {
    public static final String COOKIE_NAME = "WOORIDURI_AUTH";

    private final AuthTokenService tokens;

    public AuthCookieFilter(AuthTokenService tokens) {
        this.tokens = tokens;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 쿠키가 없거나 위조·만료된 토큰이면 요청을 그대로 넘기고, 유효하면 요청자 정보를 붙여 넘깁니다.
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<LoginPrincipal> principal = token(request).flatMap(tokens::verify);
        chain.doFilter(principal.<HttpServletRequest>map(p -> new AuthenticatedRequest(request, p)).orElse(request),
                response);
    }

    private static Optional<String> token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies).filter(c -> COOKIE_NAME.equals(c.getName())).map(Cookie::getValue)
                .filter(v -> !v.isBlank()).findFirst();
    }

    // 토큰으로 확인한 사용자만 요청자로 인정합니다. 클라이언트가 보낸 헤더로는 역할을 바꿀 수 없습니다.
    private static final class AuthenticatedRequest extends HttpServletRequestWrapper {
        private final LoginPrincipal principal;

        AuthenticatedRequest(HttpServletRequest request, LoginPrincipal principal) {
            super(request);
            this.principal = principal;
        }

        @Override
        public Principal getUserPrincipal() {
            return principal;
        }

        @Override
        public String getRemoteUser() {
            return principal.getName();
        }

        @Override
        public boolean isUserInRole(String role) {
            return principal.hasRole(role);
        }
    }
}
