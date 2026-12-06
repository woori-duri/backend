/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 은행 정산 프로세스 목록과 요청별 판매자 항목을 조회하는 API를 제공합니다.
 */
package com.woori.wooriduri.settlement.controller;

import com.woori.wooriduri.settlement.dto.SettlementItemListResponse;
import com.woori.wooriduri.settlement.dto.SettlementOperationListResponse;
import com.woori.wooriduri.settlement.service.SettlementOperationService;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settlements/operations")
public class SettlementOperationController {
    private final SettlementOperationService service;

    public SettlementOperationController(SettlementOperationService service) {
        this.service = service;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 기간·플랫폼 이름·요청 상태로 정산 운영 목록을 조회합니다.
     */
    @GetMapping
    public SettlementOperationListResponse requests(
            @RequestParam(required = false) String platformName,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.requests(platformName, status, from, to, page, size);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 정산 요청에 포함된 판매자별 처리 상태를 조회합니다.
     */
    @GetMapping("/{requestId}/items")
    public SettlementItemListResponse items(@PathVariable long requestId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.items(requestId, page, size);
    }
}
