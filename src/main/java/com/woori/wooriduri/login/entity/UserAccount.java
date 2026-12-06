/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 은행 DB user_account의 로그인 계정 한 건과 연결된 플랫폼·입점사 이름을 담습니다.
 */
package com.woori.wooriduri.login.entity;

public record UserAccount(
        long userId,
        String username,
        String passwordHash,
        String role,
        boolean active,
        Long platformId,
        String platformName,
        Long merchantId,
        String merchantName) {
}
