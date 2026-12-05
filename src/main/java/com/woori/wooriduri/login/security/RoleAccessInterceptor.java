/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: /api 요청이 컨트롤러에 닿기 전에 접근 규칙을 검사해, 막을 때는 401·403 JSON으로 응답합니다.
 */
package com.woori.wooriduri.login.security;

import java.nio.charset.StandardCharsets;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class RoleAccessInterceptor implements HandlerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(RoleAccessInterceptor.class);
    private static final String UNAUTHORIZED_BODY = "{\"code\":\"UNAUTHORIZED\",\"message\":\"로그인이 필요합니다.\"}";
    private static final String FORBIDDEN_BODY = "{\"code\":\"FORBIDDEN\",\"message\":\"이 작업을 할 권한이 없습니다.\"}";

    private final AccessPolicy policy;
    private final boolean enforce;

    public RoleAccessInterceptor(AccessPolicy policy, @Value("${app.auth.enforce:false}") boolean enforce) {
        this.policy = policy;
        this.enforce = enforce;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 규칙을 적용하는 상태면 요청을 막고, 적용 전 상태면 막혔을 요청을 경고 로그로만 남기고 통과시킵니다.
     */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        AccessPolicy.Decision decision = policy.decide(request, path);
        if (decision == AccessPolicy.Decision.ALLOW) {
            return true;
        }
        String user = request.getUserPrincipal() == null ? "로그인 안 함" : request.getUserPrincipal().getName();
        if (!enforce) {
            // 경로만 남기고 쿼리 문자열은 남기지 않습니다.
            log.warn("권한 규칙 적용 전이라 통과: {} {} → {} ({})", request.getMethod(), path, decision, user);
            return true;
        }
        boolean unauthenticated = decision == AccessPolicy.Decision.UNAUTHENTICATED;
        response.setStatus(unauthenticated ? HttpServletResponse.SC_UNAUTHORIZED : HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(unauthenticated ? UNAUTHORIZED_BODY : FORBIDDEN_BODY);
        return false;
    }
}
