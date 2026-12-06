/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 권한별 대시보드 조회 API를 제공합니다. 플랫폼·입점사는 로그인 세션의 소속 번호로만 조회합니다.
 */
package com.woori.wooriduri.analytics.controller;

import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse;
import com.woori.wooriduri.analytics.dto.SettlementDashboardResponse;
import com.woori.wooriduri.analytics.dto.TemplateDashboardResponse;
import com.woori.wooriduri.analytics.service.ParticipantDashboardService;
import com.woori.wooriduri.analytics.service.SettlementDashboardService;
import com.woori.wooriduri.analytics.service.TemplateDashboardService;
import com.woori.wooriduri.login.security.LoginPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/analytics/dashboard")
public class DashboardController {
    private final SettlementDashboardService settlement;
    private final ParticipantDashboardService participant;
    private final TemplateDashboardService templates;

    public DashboardController(SettlementDashboardService settlement, ParticipantDashboardService participant,
                               TemplateDashboardService templates) {
        this.settlement = settlement;
        this.participant = participant;
        this.templates = templates;
    }

    @GetMapping("/templates")
    public TemplateDashboardResponse templates() {
        return templates.dashboard();
    }

    @GetMapping("/settlement")
    public SettlementDashboardResponse settlement() {
        return settlement.dashboard();
    }

    @GetMapping("/platform")
    public ParticipantDashboardResponse platform(HttpServletRequest request) {
        return participant.platform(principal(request).platformId());
    }

    @GetMapping("/merchant")
    public ParticipantDashboardResponse merchant(HttpServletRequest request) {
        return participant.merchant(principal(request).merchantId());
    }

    /** 소속 번호는 요청 값이 아니라 로그인 쿠키에서만 꺼낸다(다른 회사 번호를 넣어 조회하지 못하게). */
    private static LoginPrincipal principal(HttpServletRequest request) {
        if (request.getUserPrincipal() instanceof LoginPrincipal principal) return principal;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
