/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 정산 요청별 진행 현황과 목록 페이지 정보를 전달합니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.util.List;

public record SettlementOperationListResponse(List<RequestRow> items, int page, int size, long total) {
    public record RequestRow(String requestId, String externalRequestId, String platformName,
            String receivedAt, String status, long itemCount, long approvedCount, long heldCount,
            long paidCount, String settlementBaseAmount, String sellerPayoutAmount) {}
}
