/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 검증된 로그인 토큰에서 꺼낸 요청자 정보로, 요청의 사용자 이름과 역할 확인에 쓰입니다.
 */
package com.woori.wooriduri.login.security;

import java.security.Principal;

public record LoginPrincipal(long userId, String username, LoginRole role, Long platformId, Long merchantId)
        implements Principal {

    @Override
    public String getName() {
        return username;
    }

    public boolean hasRole(String requested) {
        return role.grantedRoles().contains(requested);
    }
}
