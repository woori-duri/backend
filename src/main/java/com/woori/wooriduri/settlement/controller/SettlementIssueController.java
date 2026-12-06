/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 운영 화면에 문제 유형별 건수, 유형별 해당 건 목록(구간 선택 가능), 구간별 지급·환불 처리 결과, 환불 완료 전체 합계 조회 API를 제공합니다.
 */
package com.woori.wooriduri.settlement.controller;

import com.woori.wooriduri.settlement.dto.SettlementProcessedResponse;
import com.woori.wooriduri.settlement.dto.SettlementRefundTotalResponse;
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

    /** 구간 처리 결과. 경로가 유형 목록과 겹치지 않게 /processed를 먼저 둔다. */
    @GetMapping("/processed")
    public SettlementProcessedResponse processed(@RequestParam String from, @RequestParam String to) {
        return service.processed(from, to);
    }

    /** 환불 완료 전체 합계(모의 자금관리 카드용). 유형 목록 경로와 겹치지 않게 고정 경로로 둔다. */
    @GetMapping("/refund-total")
    public SettlementRefundTotalResponse refundTotal() {
        return service.refundTotal();
    }

    @GetMapping("/{type}")
    public SettlementIssueListResponse list(@PathVariable String type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return service.list(type, page, size, from, to);
    }
}
