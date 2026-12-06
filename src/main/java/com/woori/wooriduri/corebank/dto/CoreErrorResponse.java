/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 계좌 조회 API의 응답 값을 전달합니다.
 */
package com.woori.wooriduri.corebank.dto;

// Apidog의 JG_Error와 동일한 형식이다. SQL이나 예외 내부 정보는 응답에 넣지 않는다.
// code는 프로그램이 오류를 구분할 값이고, message는 사용자가 읽을 안내 문구다.
// 예: {"code":"NOT_FOUND","message":"계좌가 존재하지 않습니다."}
public record CoreErrorResponse(String code, String message) {}
