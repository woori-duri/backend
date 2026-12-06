/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: PG 마감으로 만든 가맹점 배치 한 건의 배치번호, 플랫폼, 결제 수와 송금액을 담습니다.
 */
package com.woori.wooriduri.external.dto;

/** amount는 원 단위 정수 문자열이다. */
public record PgCloseBatchResponse(String batchId, String platformCode, int payments, String amount) {}
