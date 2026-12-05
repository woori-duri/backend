/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 고른 문제 유형에 해당하는 판매자 정산 항목 또는 거래 대사 건 목록을 한 페이지씩 담습니다.
 *       amountType은 금액이 판매자 정산액(SETTLEMENT)인지, 정산 계산 전이라 거래 금액(ORDER)인지 알려 줍니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.util.List;

public record SettlementIssueListResponse(String type, List<IssueRow> items, int page, int size, long total) {
    public record IssueRow(String reference, String platformName, String merchantName, String orderId,
            String amount, String amountType, String scheduledPayoutDate, String requestRef, String reason,
            String checkedAt) {}
}
