/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 테스트에서 서명 키와 시계를 지정한 토큰 서비스를 만들 수 있게 합니다.
 */
package com.woori.wooriduri.login.service;

import java.time.Clock;

public final class AuthTokenServiceTestAccess {
    private AuthTokenServiceTestAccess() {
    }

    public static AuthTokenService create(String secret, Clock clock) {
        return new AuthTokenService(secret, clock);
    }
}
