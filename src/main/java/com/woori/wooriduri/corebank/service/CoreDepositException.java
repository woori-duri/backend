/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 입금 입력·중복·업무 오류를 HTTP 상태와 함께 전달합니다.
 */
package com.woori.wooriduri.corebank.service;

import org.springframework.http.HttpStatus;

// SQL 예외나 접속 정보를 응답에 직접 노출하지 않고 업무 오류만 전달하는 예외다.
public class CoreDepositException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public CoreDepositException(HttpStatus status, String code, String message) {
        super(message); // 부모 예외에 사용자가 읽을 안내 문구를 저장한다.
        this.status = status;
        this.code = code;
    }
    public HttpStatus status() { return status; }
    public String code() { return code; }
}
