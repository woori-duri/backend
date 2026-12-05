/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 로그인한 사용자의 역할, 사용할 수 있는 권한, 소속 플랫폼·입점사를 응답합니다.
 */
package com.woori.wooriduri.login.dto;

import java.util.List;

public record AuthUserResponse(
        long userId,
        String username,
        String role,
        List<String> roles,
        Long platformId,
        String platformName,
        Long merchantId,
        String merchantName) {
}
