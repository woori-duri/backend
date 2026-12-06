/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 등록·승인 담당 대시보드에 템플릿 상태별 건수, 업종별 현황, 반려·심사 대기 목록, 최근 처리, 등록 중 플랫폼을 모아 돌려줍니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.analytics.dto.TemplateDashboardResponse;
import com.woori.wooriduri.analytics.dto.TemplateDashboardResponse.StatusCount;
import com.woori.wooriduri.analytics.repository.TemplateDashboardRepository;
import org.springframework.stereotype.Service;

@Service
public class TemplateDashboardService {
    private static final int ROWS = 10;
    private final TemplateDashboardRepository repository;
    private final BusinessCalendarService calendar;

    public TemplateDashboardService(TemplateDashboardRepository repository, BusinessCalendarService calendar) {
        this.repository = repository;
        this.calendar = calendar;
    }

    public TemplateDashboardResponse dashboard() {
        return new TemplateDashboardResponse(count("INDUSTRY"), count("PLATFORM"), repository.industries(),
            repository.byStatus("REJECTED", ROWS), repository.byStatus("IN_REVIEW", ROWS), repository.recent(6),
            repository.registering(), calendar.now());
    }

    private StatusCount count(String kind) {
        long[] c = repository.counts(kind);
        return new StatusCount(c[0], c[1], c[2], c[3]);
    }
}
