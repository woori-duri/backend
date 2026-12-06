/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 운영자의 거래·정산(주문별 정산 진행)·입점사 관리·정산 명세 조회 API를 제공합니다. 플랫폼 번호는 로그인 세션에서만 꺼냅니다.
 */
package com.woori.wooriduri.analytics.controller;

import com.woori.wooriduri.analytics.dto.PlatformMerchantListResponse;
import com.woori.wooriduri.analytics.dto.PlatformStatementItemsResponse;
import com.woori.wooriduri.analytics.dto.PlatformStatementListResponse;
import com.woori.wooriduri.analytics.dto.PlatformTransactionListResponse;
import com.woori.wooriduri.analytics.service.PlatformViewService;
import com.woori.wooriduri.login.security.LoginPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/analytics/platform")
public class PlatformViewController {
    private final PlatformViewService service;

    public PlatformViewController(PlatformViewService service) {
        this.service = service;
    }

    @GetMapping("/merchants")
    public PlatformMerchantListResponse merchants(HttpServletRequest request) {
        return service.merchants(platformId(request));
    }

    @GetMapping("/transactions")
    public PlatformTransactionListResponse transactions(HttpServletRequest request,
                                                        @RequestParam(defaultValue = "ALL") String status,
                                                        @RequestParam(required = false) String q,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return service.transactions(platformId(request), status, q, page, size);
    }

    @GetMapping("/statements")
    public PlatformStatementListResponse statements(HttpServletRequest request) {
        return service.statements(platformId(request));
    }

    @GetMapping("/statements/{date}/items")
    public PlatformStatementItemsResponse items(HttpServletRequest request,
                                                @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return service.items(platformId(request), date, page, size);
    }

    /** 요청 값이 아니라 로그인 쿠키의 플랫폼 번호만 씁니다(다른 플랫폼 조회 차단). */
    private static Long platformId(HttpServletRequest request) {
        if (request.getUserPrincipal() instanceof LoginPrincipal principal) return principal.platformId();
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
