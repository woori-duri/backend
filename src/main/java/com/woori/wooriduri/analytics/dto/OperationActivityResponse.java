/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 정산 운영 실시간 처리 로그용으로 PG·대외계·계정계·정산계의 처리 항목별 누적 건수와 금액을 조회 시각과 함께 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.Instant;
import java.util.List;

/**
 * 화면은 직전 조회와 비교해 늘어난 건수·금액만 로그 한 줄로 보여 줍니다(서버는 상태를 기억하지 않습니다).
 * key는 항목을 구분하는 고정 값, group은 PG·수집·입금·정산·지급·환불 중 하나, amount는 금액이 없는 항목이면 null입니다.
 */
public record OperationActivityResponse(Instant observedAt, List<Metric> metrics) {
    public record Metric(String key, String group, String label, long count, String amount) {}
}
