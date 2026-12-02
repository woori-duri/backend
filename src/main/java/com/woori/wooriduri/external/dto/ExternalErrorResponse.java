/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 시연용 대외계 API의 실패 응답 코드와 사용자에게 보여 줄 메시지를 담습니다.
 */
package com.woori.wooriduri.external.dto;

/** message에는 내부 오류 내용을 넣지 않는다. */
public record ExternalErrorResponse(String code, String message) {}
