/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 지급 시연 버튼으로 실제 송금한 건수와 금액, 막힌 건수를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

/** payouts는 수취인별 송금 건수다. blocked에는 아직 지급일이 안 된 건을 넣지 않는다. */
public record DemoPayoutResponse(LocalDate date, int payouts, String amount, int blocked) {}
