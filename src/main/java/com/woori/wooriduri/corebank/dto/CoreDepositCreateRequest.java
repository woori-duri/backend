/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: Apidog 명세의 실제 합산 입금 요청을 전달합니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.annotation.JsonDeserialize;

// 이 요청은 결제 목록이 아니라, 모의 은행 어댑터가 확인한 실제 송금 한 건이다.
// 모든 숫자를 String으로 받아 서비스에서 정확한 범위와 양수 여부를 검증한다.
public record CoreDepositCreateRequest(
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    @JsonProperty("bank_transaction_ref") String bankTransactionRef, // 은행 실제 거래 고유 키
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    @JsonProperty("external_deposit_id") String externalDepositId,   // PG 배치 ID: 별도 송금 간 중복 가능
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    @JsonProperty("pg_id") String pgId,                              // 해당 입금의 PG 코드
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    @JsonProperty("account_id") String accountId,                    // 입금받을 공용 재원 계좌 ID
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    @JsonProperty("counter_account_id") String counterAccountId,      // 외부자금 상대계정 ID
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    String amount,                                                  // 양수 KRW 정수 문자열
    @JsonDeserialize(using = CoreDepositStringDeserializer.class)
    String currency                                                 // 이번 계약은 KRW만 지원
) {
    // 명세의 additionalProperties:false를 지킨다. 잘못된 필드를 조용히 무시하면 금액 입력 실수를 놓친다.
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 명세에 없는 JSON 필드를 조용히 무시하지 않고 잘못된 요청으로 처리합니다.
     */
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("명세에 없는 입금 요청 필드입니다.");
    }
}
