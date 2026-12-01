/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 반환 목록과 페이지 정보, 조건에 맞는 전체 건수를 반환합니다.
 */
package com.woori.wooriduri.corebank.dto;

import java.util.List;

// total은 현재 페이지에 나온 건수가 아닌 검색 조건에 맞는 전체 건수다.
public record CoreRefundListResponse(List<CoreRefundResponse> items, int page, int size, long total) {}
