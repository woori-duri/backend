/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 담당 대시보드의 업무일 진행, 날짜별 처리 결과, 문제 유형 건수, 처리 지연·송금 확인 중 건수를 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;
import java.util.List;

public record SettlementDashboardResponse(LocalDate businessDate, LocalDate nextDate, String nextStep,
                                          List<DashboardDay> days, List<IssueCount> counts,
                                          long delayed, long transferPending, String refreshedAt) {
    public record IssueCount(String type, String label, long count) {}
}
