/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자·플랫폼 운영자가 남긴 정산 문의 목록과 각 문의의 요청자, 대상 정산 건, 처리 상태, 은행 답변, 상태별 건수를 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

import java.util.List;

/** 시각은 ISO-8601 UTC 문자열입니다. status: RECEIVED · IN_REVIEW · ANSWERED · CLOSED. counts는 상태별 건수(은행 화면용). */
public record SettlementInquiryListResponse(List<Inquiry> items, long total, List<StatusCount> counts) {
    /** requesterType: MERCHANT · PLATFORM. merchantName·orderId는 없을 수 있습니다. */
    public record Inquiry(long inquiryId, String requesterType, String platformName, String merchantName, String type,
                          Long itemId, String orderId, String content, String status, String answer,
                          String createdAt, String answeredAt) {}

    public record StatusCount(String status, long count) {}
}
