/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 정산 시연 버튼으로 새로 만든 정산 항목과 계산·자동 승인 건수를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

/** held는 이번 승인 검사에서 보류된 건수다. */
public record DemoSettleResponse(LocalDate date, int items, int calculated, int approved, int held) {}
