/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 지급 재시도의 운영 사유와 요청자가 마지막에 확인한 상태를 받습니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.annotation.JsonDeserialize;

public record CoreTransferRetryRequest(
    @JsonDeserialize(using = CoreDepositStringDeserializer.class) String reason,
    @JsonProperty("expected_status")
    @JsonDeserialize(using = CoreDepositStringDeserializer.class) String expectedStatus
) {
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 금액이나 계좌 등 재시도에서 바꿀 수 없는 필드의 입력을 거절합니다.
     */
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("명세에 없는 지급 재시도 필드입니다.");
    }
}
