/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 모의 자금관리 화면에 줄 계좌 목록(계좌번호 가림)과 종류별 계좌 수·잔액 합계를 담습니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record CoreAccountListResponse(
    List<CoreAccountResponse> items,
    int page,
    int size,
    long total,
    List<TypeSummary> summary
) {
    public record TypeSummary(
        @JsonProperty("owner_type") String ownerType,
        long accounts,
        String balance,
        @JsonProperty("held_balance") String heldBalance
    ) {}
}
