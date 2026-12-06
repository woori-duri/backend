/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 명세의 합산 입금 결과 15개 필드를 반환합니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;

// nullable인 두 필드도 명세의 필수 키이므로 값이 없어도 JSON에 null로 포함한다.
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CoreDepositResponse(
    @JsonProperty("deposit_id") String depositId,                    // 서버가 부여한 입금 ID
    @JsonProperty("external_deposit_id") String externalDepositId,  // PG 배치 식별자
    @JsonProperty("pg_id") String pgId,
    @JsonProperty("account_id") String accountId,
    @JsonProperty("counter_account_id") String counterAccountId,
    String amount,                                                  // 실제 도착 금액
    @JsonProperty("payload_hash") String payloadHash,               // 정규화한 업무 내용의 SHA-256
    @JsonProperty("deposit_status") String depositStatus,           // 원장 반영까지 성공하면 SUCCEEDED
    @JsonProperty("reserved_amount") String reservedAmount,         // 이후 지급 예약액
    @JsonProperty("paid_amount") String paidAmount,                 // 이후 누적 지급액
    @JsonProperty("returned_amount") String returnedAmount,         // 이후 누적 반환액
    @JsonProperty("deposited_at") String depositedAt,               // UTC 입금 확정 시각
    @JsonProperty("bank_transaction_ref") String bankTransactionRef,// 같은 은행 거래의 중복 방지 키
    @JsonProperty("manifest_message_id") String manifestMessageId,  // 명세 미연결 시 null
    @JsonProperty("reconciliation_status") String reconciliationStatus // 이번 단계는 PENDING
) {}
