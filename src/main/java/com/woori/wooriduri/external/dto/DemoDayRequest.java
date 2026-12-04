/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 정산·지급 시연 버튼에서 고른 날짜를 받습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

public record DemoDayRequest(LocalDate date) {}
