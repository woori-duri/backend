/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 판매자 정산 항목 하나가 생성부터 지급까지 거친 처리 이력을 시간순으로 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.time.LocalDateTime;
import java.util.List;

public record SettlementItemHistoryResponse(long itemId, List<Event> events) {
    /** tone: DONE(정상 진행) · HOLD(보류·멈춤) · INFO(대기). at은 UTC입니다. */
    public record Event(String type, String title, String detail, String tone, LocalDateTime at) {}
}
