/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 로그인 없이 쓰는 도입 전 체험 API(승인 규칙 조회·정산 계산·도입 신청)를 제공하고, 접속지별 요청 횟수를 제한합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.woori.wooriduri.regist.dto.OnboardingRequestCreateRequest;
import com.woori.wooriduri.regist.dto.TrialRuleResponse;
import com.woori.wooriduri.regist.dto.TrialSimulationRequest;
import com.woori.wooriduri.regist.dto.TrialSimulationResponse;
import com.woori.wooriduri.regist.service.OnboardingRequestService;
import com.woori.wooriduri.regist.service.TrialRateLimiter;
import com.woori.wooriduri.regist.service.TrialSimulationService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/trial")
public class PublicTrialController {
    private final TrialSimulationService simulation;
    private final OnboardingRequestService onboarding;
    private final TrialRateLimiter limiter;

    public PublicTrialController(TrialSimulationService simulation, OnboardingRequestService onboarding,
                                 TrialRateLimiter limiter) {
        this.simulation = simulation;
        this.onboarding = onboarding;
        this.limiter = limiter;
    }

    @GetMapping("/rules")
    public TrialRuleResponse rules(HttpServletRequest request) {
        limiter.check("rules", request.getRemoteAddr(), 60, Duration.ofMinutes(1));
        return simulation.rules();
    }

    @PostMapping("/simulate")
    public TrialSimulationResponse simulate(HttpServletRequest request, @RequestBody TrialSimulationRequest body) {
        limiter.check("simulate", request.getRemoteAddr(), 30, Duration.ofMinutes(1));
        return simulation.simulate(body);
    }

    @PostMapping("/onboarding-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> apply(HttpServletRequest request, @RequestBody OnboardingRequestCreateRequest body) {
        limiter.check("onboarding", request.getRemoteAddr(), 5, Duration.ofMinutes(10));
        return Map.of("requestId", onboarding.create(body));
    }
}
