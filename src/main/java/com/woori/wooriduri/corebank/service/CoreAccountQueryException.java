/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 계좌 조회 규칙과 오류를 처리합니다.
 */
package com.woori.wooriduri.corebank.service;

import org.springframework.http.HttpStatus;

// 프로젝트가 정의한 조회 오류다. RuntimeException을 상속하여 throw로 처리를 중단할 수 있다.
// 오류 처리기가 status/code/message를 읽어 API 응답을 만든다.
public class CoreAccountQueryException extends RuntimeException {
    // HTTP 상태: 잘못된 요청 400, 미인증 401, 권한 없음 403, 대상 없음 404 등.
    private final HttpStatus status;
    // 클라이언트가 오류 종류를 구분할 문자열 코드다(예: NOT_FOUND).
    private final String code;

    public CoreAccountQueryException(HttpStatus status, String code, String message) {
        // 부모 예외에 안내 문구를 저장한다. 이후 getMessage()로 읽을 수 있다.
        super(message);
        this.status = status;
        this.code = code;
    }

    // 오류 처리기가 생성 시 저장한 HTTP 상태와 오류 코드를 읽는 접근 메서드다.
    public HttpStatus status() { return status; }
    public String code() { return code; }
}
