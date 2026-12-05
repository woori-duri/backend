/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 등록·승인 담당 대시보드의 템플릿 상태별 건수, 업종별 현황, 반려·심사 대기 목록, 최근 처리, 등록 중인 플랫폼을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDateTime;
import java.util.List;

public record TemplateDashboardResponse(StatusCount industry, StatusCount platform, List<IndustryRow> industries,
                                        List<TemplateRow> rejected, List<TemplateRow> inReview,
                                        List<TemplateRow> recent, List<PlatformRow> registering, String refreshedAt) {

    public record StatusCount(long draft, long inReview, long rejected, long approved) {}

    public record IndustryRow(long industryId, String name, long approved, long inReview, long rejected, long draft,
                              long activePlatforms, long registeringPlatforms) {}

    /** kind: INDUSTRY · PLATFORM. at은 플랫폼 템플릿이면 작성 시각, 최근 처리면 승인 시각(UTC)입니다. */
    public record TemplateRow(String kind, long templateId, String target, String industryName, String version,
                              String status, String reason, LocalDateTime at) {}

    public record PlatformRow(long platformId, String name, String industryName, String status,
                              boolean industryTemplateReady) {}
}
