/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자의 정산 예정·내역, 정산 명세서(지급일별·주문별), 지급 계좌 조회 API를 제공합니다. 입점사 번호는 로그인 세션에서만 꺼냅니다.
 */
package com.woori.wooriduri.analytics.controller;

import com.woori.wooriduri.analytics.dto.MerchantAccountResponse;
import com.woori.wooriduri.analytics.dto.MerchantSettlementListResponse;
import com.woori.wooriduri.analytics.dto.MerchantStatementListResponse;
import com.woori.wooriduri.analytics.dto.PlatformStatementItemsResponse;
import com.woori.wooriduri.analytics.service.MerchantViewService;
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
@RequestMapping("/api/analytics/merchant")
public class MerchantViewController {
    private final MerchantViewService service;

    public MerchantViewController(MerchantViewService service) {
        this.service = service;
    }

    @GetMapping("/settlements")
    public MerchantSettlementListResponse settlements(HttpServletRequest request,
                                                      @RequestParam(defaultValue = "ALL") String status,
                                                      @RequestParam(required = false) String q,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return service.settlements(merchantId(request), status, q, page, size);
    }

    @GetMapping("/statements")
    public MerchantStatementListResponse statements(HttpServletRequest request) {
        return service.statements(merchantId(request));
    }

    @GetMapping("/statements/{date}/items")
    public PlatformStatementItemsResponse items(HttpServletRequest request,
                                                @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return service.items(merchantId(request), date, page, size);
    }

    @GetMapping("/account")
    public MerchantAccountResponse account(HttpServletRequest request) {
        return service.account(merchantId(request));
    }

    /** 요청 값이 아니라 로그인 쿠키의 입점사 번호만 씁니다(다른 입점사 조회 차단). */
    private static Long merchantId(HttpServletRequest request) {
        if (request.getUserPrincipal() instanceof LoginPrincipal principal) return principal.merchantId();
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
