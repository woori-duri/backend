/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: Apidog 명세의 PG 전액 반환 결과를 반환합니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

// ID와 원화 금액은 브라우저에서도 정확히 유지되도록 문자열로 보낸다.
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CoreRefundResponse(
    @JsonProperty("refund_id") String refundId,
    @JsonProperty("deposit_id") String depositId,
    @JsonProperty("from_account_id") String fromAccountId,
    @JsonProperty("to_account_id") String toAccountId,
    String amount,
    @JsonProperty("payload_hash") String payloadHash,
    String status,
    @JsonProperty("attempt_count") long attemptCount,
    @JsonProperty("failure_reason") String failureReason,
    @JsonProperty("requested_at") String requestedAt,
    @JsonProperty("completed_at") String completedAt,
    @JsonProperty("payment_record_id") String paymentRecordId
) {}
