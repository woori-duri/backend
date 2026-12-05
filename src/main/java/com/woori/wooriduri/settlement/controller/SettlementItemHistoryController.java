/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 판매자 정산 항목 하나의 처리 이력 조회 API를 제공합니다.
 */
package com.woori.wooriduri.settlement.controller;

import com.woori.wooriduri.settlement.dto.SettlementItemHistoryResponse;
import com.woori.wooriduri.settlement.service.SettlementItemHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SettlementItemHistoryController {
    private final SettlementItemHistoryService service;

    public SettlementItemHistoryController(SettlementItemHistoryService service) {
        this.service = service;
    }

    @GetMapping("/api/settlements/operations/items/{itemId}/history")
    public SettlementItemHistoryResponse history(@PathVariable long itemId) {
        return service.history(itemId);
    }
}
