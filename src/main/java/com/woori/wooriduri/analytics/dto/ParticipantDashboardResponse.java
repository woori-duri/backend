/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼·입점사 대시보드에 보여 줄 자기 소속 정산 요약, 날짜별 흐름, 입점사별 현황, 다가오는 지급, 주문 목록(주문별 플랫폼 수수료 포함)을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;
import java.util.List;

public record ParticipantDashboardResponse(String scope, String platformName, String merchantName,
                                           LocalDate businessDate, Summary summary, List<DashboardDay> days,
                                           List<MerchantRow> merchants, List<Upcoming> upcoming,
                                           List<OrderRow> orders, List<OrderRow> issues, String refreshedAt) {

    /** month*: 업무일이 속한 달의 주문(취소 제외), paid: 지금까지 받은 지급, due: 승인됐고 지급일을 기다리는 건. */
    public record Summary(long monthOrderCount, String monthOrderAmount, long monthUsedCount,
                          long paidCount, String paidAmount, LocalDate lastPaidDate,
                          long dueCount, String dueAmount, LocalDate nextDate, long nextCount, String nextAmount,
                          long waitingUsage, long held, long totalItems, long refundCount, String refundAmount) {}

    public record MerchantRow(long merchantId, String name, String status, long paidCount, String paidAmount,
                              long dueCount, String dueAmount, LocalDate nextDate, long waitingUsage, long held) {}

    public record Upcoming(LocalDate date, String merchantName, long count, String amount) {}

    /** status: PAID · DUE · WAITING_USAGE · HELD · PENDING. amountIsOrder면 정산액 계산 전이라 거래 금액입니다.
     *  platformFee: 지급 완료면 플랫폼 계좌로 실제 송금된 수수료, 아니면 계산된 수수료, 계산 전이면 null입니다. */
    public record OrderRow(long itemId, String orderId, String merchantName, LocalDate orderedDate,
                           LocalDate usedDate, String amount, boolean amountIsOrder, LocalDate payoutDate,
                           LocalDate paidDate, String status, String reason, String platformFee) {}
}
