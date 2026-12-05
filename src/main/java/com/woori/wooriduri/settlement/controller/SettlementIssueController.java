/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 정산 운영 화면에 문제 유형별 건수와 유형별 해당 건 목록 조회 API를 제공합니다.
 */
package com.woori.wooriduri.settlement.controller;

import com.woori.wooriduri.settlement.dto.SettlementIssueListResponse;
import com.woori.wooriduri.settlement.dto.SettlementIssueSummaryResponse;
import com.woori.wooriduri.settlement.service.SettlementIssueService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settlements/operations/issues")
public class SettlementIssueController {
    private final SettlementIssueService service;

    public SettlementIssueController(SettlementIssueService service) {
        this.service = service;
    }

    @GetMapping
    public SettlementIssueSummaryResponse summary() {
        return service.summary();
    }

    @GetMapping("/{type}")
    public SettlementIssueListResponse list(@PathVariable String type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.list(type, page, size);
    }
}
