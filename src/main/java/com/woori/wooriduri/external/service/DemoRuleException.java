/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 시연 순서나 조건에 맞지 않는 버튼 요청을 거절한 이유를 코드와 안내 문구로 전달합니다.
 */
package com.woori.wooriduri.external.service;

/** 메시지는 화면에 그대로 보여 주므로 내부 오류 내용을 넣지 않는다. */
public class DemoRuleException extends RuntimeException {
    private final String code;

    public DemoRuleException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
