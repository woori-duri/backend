/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 같은 대외계 작업(PG 마감, 마감 수집)이 이미 실행 중일 때 새 실행을 거절했음을 알립니다.
 */
package com.woori.wooriduri.external.service;

/** 시연 버튼 연타나 스케줄과 버튼의 동시 실행을 한 서버 안에서 막는다. */
public class ExternalJobBusyException extends RuntimeException {
    public ExternalJobBusyException(String job) {
        super(job + " 작업이 이미 실행 중입니다.");
    }
}
