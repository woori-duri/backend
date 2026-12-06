/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 등록 담당이 보는 도입 신청 목록과 신청별 회사·담당자 연락처·업종·규칙·체험 요약·처리 상태, 상태별 건수를 담습니다.
 */
package com.woori.wooriduri.regist.dto;

import java.util.List;

/** status: RECEIVED(새 신청) · CONTACTED(연락함) · CLOSED(종료). 시각은 ISO-8601 UTC. */
public record OnboardingRequestListResponse(List<Item> items, long total, List<StatusCount> counts) {
    public record Item(long requestId, String companyName, String contactName, String contactEmail, String contactPhone,
                       String industryName, String templateVersion, Integer monthlyOrderCount, String message,
                       String trialSummary, String status, String createdAt) {}

    public record StatusCount(String status, long count) {}
}
