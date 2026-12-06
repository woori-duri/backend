/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 정산 요청별 진행 현황과 목록 페이지 정보를 전달합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 요청마다 보류 사유별 건수 요약(holdReasons, 예: "승인 계약 미확인 3건, 계좌 오류 1건")을 함께 전달하도록 추가했습니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.util.List;

public record SettlementOperationListResponse(List<RequestRow> items, int page, int size, long total) {
    public record RequestRow(String requestId, String externalRequestId, String platformName,
            String receivedAt, String status, long itemCount, long approvedCount, long heldCount,
            long paidCount, String settlementBaseAmount, String sellerPayoutAmount, String holdReasons) {}
}
