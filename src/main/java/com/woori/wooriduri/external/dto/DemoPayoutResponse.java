/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 지급 버튼으로 실제 송금한 건수와 금액, 막힌 건수, 같은 단계에서 승인·완료된 환불 건수와 환불 금액을 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

/** payouts는 수취인별 송금 건수다. blocked에는 아직 지급일이 안 된 건을 넣지 않는다. refundAmount는 이번에 고객 환불이 끝난 금액이다. */
public record DemoPayoutResponse(LocalDate date, int payouts, String amount, int blocked,
        int refundsApproved, int refundsCompleted, String refundAmount) {
    public DemoPayoutResponse(LocalDate date, int payouts, String amount, int blocked) {
        this(date, payouts, amount, blocked, 0, 0, "0");
    }
}
