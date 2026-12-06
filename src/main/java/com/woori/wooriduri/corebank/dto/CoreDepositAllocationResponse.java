/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 입금에 귀속된 결제 목록과 조회 기준 시각을 표현합니다.
 */
package com.woori.wooriduri.corebank.dto;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;

// ID와 금액은 큰 숫자도 브라우저에서 정확히 전달되도록 문자열로 보낸다.
public record CoreDepositAllocationResponse(
    @JsonProperty("deposit_id") String depositId,
    List<Item> items,
    @JsonProperty("data_as_of") String dataAsOf
) {
    public record Item(
        @JsonProperty("payment_record_id") String paymentRecordId,
        @JsonProperty("payment_id") String paymentId,
        @JsonProperty("order_id") String orderId,
        @JsonProperty("platform_code") String platformCode,
        @JsonProperty("allocated_amount") String allocatedAmount,
        @JsonProperty("reserved_amount") String reservedAmount,
        @JsonProperty("paid_amount") String paidAmount,
        @JsonProperty("returned_amount") String returnedAmount,
        @JsonProperty("available_amount") String availableAmount
    ) {}
}
