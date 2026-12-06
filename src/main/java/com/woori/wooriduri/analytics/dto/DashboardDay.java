/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 대시보드의 업무일 하루 칸(진행 단계, 그날 처리한 지급·환불, 그날 지급일인 대기 건, PG 결제)을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;

/**
 * state: DONE(4단계 끝) · RUNNING(일부 단계 끝) · NEXT(다음에 처리할 날) · PENDING(아직)
 * paid·refund는 그날 ④ 지급 처리 구간에 끝난 건, due는 그날이 지급일인데 아직 안 나간 승인 건입니다.
 */
public record DashboardDay(LocalDate date, boolean weekend, int stepsDone, String state,
                           long paidCount, String paidAmount, long refundCount, String refundAmount,
                           long dueCount, String dueAmount, long pgCount, String pgAmount) {}
