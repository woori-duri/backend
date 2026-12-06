/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 결제일 하루치 PG 입금의 건수와 총액, 플랫폼별 금액을 시연 화면에 전달합니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;
import java.util.List;

/** amount는 원 단위 정수 문자열이다. */
public record DemoDepositResponse(LocalDate date, int deposits, String amount, List<PlatformDeposit> platforms) {
    /** 정산명세가 아직 없는 입금은 platformCode가 null이다. */
    public record PlatformDeposit(String platformCode, int deposits, String amount) {}
}
