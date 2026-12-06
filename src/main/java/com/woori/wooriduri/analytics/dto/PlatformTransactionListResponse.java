/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 운영자의 거래·정산 화면에 상태별 건수·금액·플랫폼 수수료와 고른 상태의 주문별 정산 진행 목록을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse.OrderRow;
import java.util.List;

/** status는 ALL 또는 OrderRow.status 값입니다. 금액은 원 단위 문자열입니다. */
public record PlatformTransactionListResponse(String platformName, String status, List<StatusCount> counts,
                                              List<OrderRow> items, int page, int size, long total,
                                              String refreshedAt) {
    /** platformFee: 그 상태 건들의 플랫폼 수수료 합(지급 완료는 실제 송금액, 계산 전 건은 빠짐). */
    public record StatusCount(String status, long count, String amount, String platformFee) {}
}
