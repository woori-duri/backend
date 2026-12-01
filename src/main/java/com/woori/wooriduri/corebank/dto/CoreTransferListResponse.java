/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 지급 이체 목록 한 페이지와 전체 검색 건수를 반환합니다.
 */
package com.woori.wooriduri.corebank.dto;

import java.util.List;

// total은 현재 페이지의 건수가 아니라 검색 조건에 맞는 전체 건수다.
public record CoreTransferListResponse(List<CoreTransferResponse> items, int page, int size, long total) {}
