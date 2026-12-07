/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 정산 운영 화면의 실시간 처리 로그가 5초마다 부르는 처리 항목별 누적 건수·금액 조회 API를 제공합니다.
 */
package com.woori.wooriduri.analytics.controller;

import com.woori.wooriduri.analytics.dto.OperationActivityResponse;
import com.woori.wooriduri.analytics.service.OperationActivityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analytics/operations")
public class OperationActivityController {
    private final OperationActivityService activity;

    public OperationActivityController(OperationActivityService activity) {
        this.activity = activity;
    }

    @GetMapping("/activity")
    public OperationActivityResponse activity() {
        return activity.snapshot();
    }
}
