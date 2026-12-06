/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 처리 시각 구간 안에 끝난 판매자 지급과 고객 환불의 건수·금액을 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

/** 금액은 원 단위 문자열이다. paidCount는 판매자 지급 건수(정산 항목 기준)다. */
public record SettlementProcessedResponse(long paidCount, String paidAmount, long refundCount, String refundAmount) {}
