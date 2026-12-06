/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 로그인 요청의 아이디와 비밀번호를 받습니다.
 */
package com.woori.wooriduri.login.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank @Size(max = 64) String username,
        @NotBlank @Size(max = 72) String password) {

    // 로그나 예외 메시지에 비밀번호가 찍히지 않게 합니다.
    @Override
    public String toString() {
        return "LoginRequest[username=" + username + ", password=***]";
    }
}
