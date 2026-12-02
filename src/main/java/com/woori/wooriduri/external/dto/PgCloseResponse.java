/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 시연 화면에 보여 줄 PG 마감 결과(배치 수, 결제 수, 송금 총액, 배치별 내역)를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;
import java.util.List;

/** 이미 마감한 날짜를 다시 요청하면 batches가 0이다. amount는 원 단위 정수 문자열이다. */
public record PgCloseResponse(LocalDate date, int batches, int payments, String amount, int insufficient,
                              List<PgCloseBatchResponse> items) {}
