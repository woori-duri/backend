/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 시연을 시작할 첫 결제일(KST)을 전달합니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

public record DemoStartRequest(LocalDate date) {}
