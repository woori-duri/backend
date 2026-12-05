/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 정산 운영 화면의 문제 유형별(정상 지급·대사 불일치·잔액 부족·계좌 오류·보류·대기 사유) 건수를 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.util.List;

public record SettlementIssueSummaryResponse(List<TypeCount> types) {
    public record TypeCount(String type, String label, long count) {}
}
