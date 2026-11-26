/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿 생성 실패의 오류 코드와 HTTP 상태를 전달합니다.
 */
package com.woori.wooriduri.regist.exception;

import org.springframework.http.HttpStatus;

/** Safe public errors: never retain upstream response bodies, headers or causes. */
public class GenerationException extends RuntimeException {
    private final String code;
    private final HttpStatus status;
    public GenerationException(String code, HttpStatus status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }
    public String getCode() { return code; }
    public HttpStatus getStatus() { return status; }
    public static GenerationException invalid() {
        return new GenerationException("AI_RESPONSE_INVALID", HttpStatus.BAD_GATEWAY,
                "AI 응답이 검증 기준을 충족하지 않아 저장하지 않았습니다.");
    }
}
