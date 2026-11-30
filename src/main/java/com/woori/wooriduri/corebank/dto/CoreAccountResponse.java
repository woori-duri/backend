/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 마스킹된 계좌번호와 계좌 상세 조회 결과를 전달합니다.
 */
package com.woori.wooriduri.corebank.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

// record는 조회 결과를 전달하는 불변 객체다. 금액과 ID는 JSON 숫자 정밀도 손실을 막기 위해 문자열로 보낸다.
// record는 생성자와 값 접근 메서드를 자동 제공한다. 이 응답의 각 필드는 생성 후 다시 대입할 수 없다.
// @JsonProperty는 Java 이름(accountId)과 API JSON 이름(account_id)을 연결한다.
public record CoreAccountResponse(
    // 내부 계좌 식별자다. 계좌번호와 다르다.
    @JsonProperty("account_id") String accountId,
    // 계좌 용도: FUND(재원), MERCHANT(입점사), PLATFORM(플랫폼) 등.
    @JsonProperty("owner_type") String ownerType,
    // 계좌 소유자를 업무 데이터와 연결하는 참조값이다. 해석할 때 owner_type도 함께 봐야 한다.
    @JsonProperty("owner_ref") String ownerRef,
    // 응답 형식을 유지하기 위한 표시값이다. 계좌번호 전체가 가려진 문자열을 담는다.
    @JsonProperty("account_number") String accountNumber,
    // 현재 총 잔액이다. 문자열 타입이지만 내용은 원화 정수 금액이다.
    String balance,
    // 진행 중인 지급 등에 사용하려고 확보해 둔 예약액이다. 별도 입금액이 아니다.
    @JsonProperty("held_balance") String heldBalance,
    // 계좌 상태: ACTIVE(사용), FROZEN(동결), CLOSED(해지).
    String status,
    // DB 최종 변경 시각이다. Z로 끝나는 UTC ISO 8601 문자열로 전달한다.
    @JsonProperty("updated_at") String updatedAt,
    // 계정계에 등록된 예금주 이름이다.
    @JsonProperty("holder_name") String holderName
) {}
