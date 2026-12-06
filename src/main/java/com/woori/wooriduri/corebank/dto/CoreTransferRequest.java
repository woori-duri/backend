/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 승인된 지급 지시 번호만 이체 요청으로 받습니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.annotation.JsonDeserialize;

public record CoreTransferRequest(
    @JsonProperty("payout_id")
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    String payoutId
) {
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 요청자가 금액이나 수취 계좌 등을 직접 넣으면 거절합니다.
     */
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("명세에 없는 지급 요청 필드입니다.");
    }
}
