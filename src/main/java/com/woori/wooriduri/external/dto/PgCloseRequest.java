/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 시연 화면의 PG 마감 버튼이 마감할 결제일(KST)을 전달합니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

/** date: 마감할 결제일. 한국 시간 00:00~23:59:59 승인 결제가 대상이다. */
public record PgCloseRequest(LocalDate date) {}
