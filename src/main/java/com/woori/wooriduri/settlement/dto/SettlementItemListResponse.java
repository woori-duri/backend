/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 정산 요청에 속한 판매자별 계산·승인·지급 상태를 전달합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 항목 묶음(itemGroup: HELD 확인 필요·IN_PROGRESS 진행 중·DONE 끝남), 한국어 사유(reason), 정산 전 거래 금액(orderAmount)을 함께 전달하도록 추가했습니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.util.List;

public record SettlementItemListResponse(List<ItemRow> items, int page, int size, long total) {
    public record ItemRow(String itemId, String orderId, String merchantName, String tradeStatus,
            String tradeReason,
            String eligibilityStatus, String eligibilityReason, String calculationStatus,
            String calculationReason, String approvalStatus, String settlementBaseAmount,
            String platformFeeAmount, String sellerSettlementAmount, String scheduledPayoutDate,
            String merchantPayoutStatus, String platformPayoutStatus,
            String itemGroup, String reason, String orderAmount) {}
}
