/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 범위(항공·의약품)의 환불 완료 전체 건수와 금액을 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

/** 금액은 원 단위 문자열이다. 고객 환불 완료와 은행 반환 완료를 모두 포함한다. */
public record SettlementRefundTotalResponse(long count, String amount) {}
