/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 입금·지급·반환의 계좌 변동 원장 한 행을 반환합니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

// 원거래 세 번호 중 하나만 값이 있고, 나머지 두 필드는 명세대로 null을 반환한다.
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CoreLedgerEntryResponse(
    @JsonProperty("entry_id") String entryId,
    @JsonProperty("deposit_id") String depositId,
    @JsonProperty("transfer_payout_id") String transferPayoutId,
    @JsonProperty("refund_id") String refundId,
    @JsonProperty("account_id") String accountId,
    @JsonProperty("entry_side") String entrySide,
    String amount,
    @JsonProperty("balance_after") String balanceAfter,
    @JsonProperty("occurred_at") String occurredAt
) {}
