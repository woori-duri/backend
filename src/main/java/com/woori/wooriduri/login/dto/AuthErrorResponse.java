/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 로그인 실패와 인증 필요 오류의 코드와 메시지를 응답합니다.
 */
package com.woori.wooriduri.login.dto;

public record AuthErrorResponse(String code, String message) {
}
