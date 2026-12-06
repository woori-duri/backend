/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자의 정산 예정·내역 화면에 상태별 건수·금액과 주문별 정산 계산 내역·진행 상태를 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;
import java.util.List;

/** 금액은 원 단위 문자열입니다. status는 ALL 또는 Row.status 값입니다. */
public record MerchantSettlementListResponse(String merchantName, String platformName, String status,
                                             List<StatusCount> counts, List<Row> items, int page, int size,
                                             long total, String refreshedAt) {
    /** amount: 판매대금 합(정산 계산 전 건은 주문 금액). */
    public record StatusCount(String status, long count, String amount) {}

    /** 계산 내역(base~sellerAmount)은 정산 계산 전이면 null입니다. status: PAID · DUE · PENDING · WAITING_USAGE · HELD. */
    public record Row(long itemId, String orderId, LocalDate orderedDate, LocalDate usedDate, String orderAmount,
                      String baseAmount, String discountAmount, String pgFeeAmount, String platformFeeAmount,
                      String sellerAmount, LocalDate payoutDate, LocalDate paidDate, String status, String reason) {}
}
