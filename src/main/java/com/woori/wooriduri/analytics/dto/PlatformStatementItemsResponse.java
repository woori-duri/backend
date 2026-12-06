/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 명세서 한 장(업무일)에 들어간 주문별 정산 금액 목록을 페이지 단위로 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;
import java.util.List;

public record PlatformStatementItemsResponse(LocalDate date, List<Item> items, int page, int size, long total) {
    public record Item(long itemId, String orderId, String merchantName, LocalDate usedDate, String baseAmount,
                       String platformFeeAmount, String sellerAmount, String paidAt) {}
}
