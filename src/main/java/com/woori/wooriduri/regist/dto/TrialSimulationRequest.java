/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험 계산 요청으로, 고른 승인 규칙과 거래 출처(업종 예시 데이터 또는 올린 CSV 거래)·체험 기간을 담습니다.
 */
package com.woori.wooriduri.regist.dto;

import java.util.List;

/** source: SAMPLE(업종 예시 데이터, weeks 1~4) · UPLOAD(trades 최대 5,000건, 저장하지 않음). */
public record TrialSimulationRequest(Long templateId, String source, Integer weeks, List<Trade> trades) {
    /** 시각은 한국 시간 "yyyy-MM-dd" 또는 "yyyy-MM-dd HH:mm". completedAt이 없으면 이용 전입니다. */
    public record Trade(String orderId, String paidAt, String completedAt, Long amount, Boolean canceled) {}
}
