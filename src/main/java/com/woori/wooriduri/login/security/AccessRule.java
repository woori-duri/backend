/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: API 한 묶음(HTTP 방식과 경로)에 들어갈 수 있는 사람을 정의합니다.
 */
package com.woori.wooriduri.login.security;

import java.util.Set;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public record AccessRule(String method, PathPattern pattern, Access access, Set<String> roles) {

    public enum Access {
        /** 로그인하지 않아도 됩니다. */
        PUBLIC,
        /** 로그인만 하면 됩니다. */
        AUTHENTICATED,
        /** 지정한 역할 중 하나가 있어야 합니다. */
        ROLES
    }

    static AccessRule of(String method, String path, Access access, String... roles) {
        return new AccessRule(method, PathPatternParser.defaultInstance.parse(path), access, Set.of(roles));
    }

    public boolean matches(String requestMethod, String path) {
        return method.equalsIgnoreCase(requestMethod) && pattern.matches(PathContainer.parsePath(path));
    }
}
