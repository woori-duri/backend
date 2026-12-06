/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자·플랫폼 운영자의 정산 문의 접수와 내 문의 조회, 은행 정산 담당의 문의함 조회·처리 상태 변경·답변 API를 제공합니다. 소속·사용자 번호는 로그인 세션에서만 꺼냅니다.
 */
package com.woori.wooriduri.settlement.controller;

import com.woori.wooriduri.login.security.LoginPrincipal;
import com.woori.wooriduri.settlement.dto.SettlementInquiryAnswerRequest;
import com.woori.wooriduri.settlement.dto.SettlementInquiryCreateRequest;
import com.woori.wooriduri.settlement.dto.SettlementInquiryListResponse;
import com.woori.wooriduri.settlement.service.SettlementInquiryService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/settlements/inquiries")
public class SettlementInquiryController {
    private final SettlementInquiryService service;

    public SettlementInquiryController(SettlementInquiryService service) {
        this.service = service;
    }

    @PostMapping("/merchant")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> createForMerchant(HttpServletRequest request, @RequestBody SettlementInquiryCreateRequest body) {
        var p = principal(request);
        return Map.of("inquiryId", service.createForMerchant(p.merchantId(), p.userId(), body));
    }

    @GetMapping("/merchant")
    public SettlementInquiryListResponse listForMerchant(HttpServletRequest request,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "20") int size) {
        return service.listForMerchant(principal(request).merchantId(), page, size);
    }

    @PostMapping("/platform")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> createForPlatform(HttpServletRequest request, @RequestBody SettlementInquiryCreateRequest body) {
        var p = principal(request);
        return Map.of("inquiryId", service.createForPlatform(p.platformId(), p.userId(), body));
    }

    @GetMapping("/platform")
    public SettlementInquiryListResponse listForPlatform(HttpServletRequest request,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "20") int size) {
        return service.listForPlatform(principal(request).platformId(), page, size);
    }

    @GetMapping("/bank")
    public SettlementInquiryListResponse listForBank(@RequestParam(defaultValue = "OPEN") String status,
                                                     @RequestParam(required = false) String requester,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        return service.listForBank(status, requester, page, size);
    }

    @PutMapping("/bank/{id}")
    public Map<String, String> answer(@PathVariable long id, @RequestBody SettlementInquiryAnswerRequest body) {
        service.answer(id, body);
        return Map.of("status", body.status());
    }

    private static LoginPrincipal principal(HttpServletRequest request) {
        if (request.getUserPrincipal() instanceof LoginPrincipal principal) return principal;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
