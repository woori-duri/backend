/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 원장 목록과 전체 검색 건수를 페이지별로 반환합니다.
 */
package com.woori.wooriduri.corebank.dto;

import java.util.List;

public record CoreLedgerListResponse(List<CoreLedgerEntryResponse> items, int page, int size, long total) {}
