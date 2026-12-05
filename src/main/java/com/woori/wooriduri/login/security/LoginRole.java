/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 로그인 역할과 그 역할이 가진 권한 목록을 정의합니다. SUPER_ADMIN은 5개 업무 권한을 모두 가집니다.
 */
package com.woori.wooriduri.login.security;

import java.util.List;

public enum LoginRole {
    BANK_REGISTRAR, BANK_APPROVER, BANK_OPERATOR, PLATFORM, MERCHANT, SUPER_ADMIN;

    private static final List<String> ALL_DUTIES =
            List.of("BANK_REGISTRAR", "BANK_APPROVER", "BANK_OPERATOR", "PLATFORM", "MERCHANT");

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 역할이 실제로 사용할 수 있는 권한 목록을 돌려줍니다. 내부 시스템 역할은 사람 계정에 주지 않습니다.
     */
    public List<String> grantedRoles() {
        return this == SUPER_ADMIN ? ALL_DUTIES : List.of(name());
    }

    public static LoginRole from(String value) {
        return valueOf(value);
    }
}
