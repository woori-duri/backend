/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험 계산 결과로, 적용 규칙·기간·합계(결제·입점사 지급·플랫폼 수수료·수수료 입금 횟수·최대 은행 보관액)와 날짜별 지급·은행 보관 잔액, 거래 한 건 예시, 상태별 예시 거래를 담습니다.
 */
package com.woori.wooriduri.regist.dto;

import java.util.List;

/** 금액은 원 단위, 날짜는 한국 날짜 yyyy-MM-dd. */
public record TrialSimulationResponse(String source, TrialRuleResponse.Rule rule, String industryName, Period period,
                                      Summary summary, List<Day> days, Example example, List<Row> rows) {
    public record Period(String start, String end, int weeks) {}

    /**
     * avgDaysToPayout: 결제일부터 지급일까지 평균 달력일(소수 첫째 자리). laterPayoutCount: 그래프 범위 뒤에 지급되는 건.
     * feeDepositCount: 플랫폼 수수료가 입금되는 날 수(지급일 수). maxHeld·maxHeldDate: 은행 보관 잔액이 가장 컸던 날과 금액.
     */
    public record Summary(long orderCount, long orderAmount, long refundCount, long refundAmount, long beforeUsageCount,
                          long beforeUsageAmount, long payoutCount, long sellerAmount, long platformFee, long shiftedCount,
                          String avgDaysToPayout, long laterPayoutCount, long feeDepositCount, long maxHeld,
                          String maxHeldDate) {}

    /** paidAmount: 그날 결제로 들어온 돈, refundAmount: 그날 환불로 나간 돈, heldAmount: 그날 끝 은행 보관 잔액. */
    public record Day(String date, boolean weekend, long count, long sellerAmount, long platformFee, long shiftedCount,
                      long paidAmount, long refundAmount, long heldAmount) {}

    public record Example(String orderId, long amount, String paidDate, String completedDate, String qualifiedDate,
                          String payoutDate, String payoutTime, long sellerAmount, long platformFee, long pgFee,
                          boolean shifted) {}

    /** status: PAID(지급) · SHIFTED(주말·휴일 순연) · BEFORE_USAGE(이용 전) · REFUNDED(이용 전 환불). */
    public record Row(String orderId, long amount, String paidDate, String completedDate, String payoutDate,
                      long sellerAmount, long platformFee, String status) {}
}
