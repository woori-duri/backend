/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 등록 담당이 예비 플랫폼의 도입 신청 목록을 보고 연락함·종료로 처리하는 API를 제공합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.woori.wooriduri.login.security.LoginPrincipal;
import com.woori.wooriduri.regist.dto.OnboardingRequestListResponse;
import com.woori.wooriduri.regist.dto.OnboardingStatusRequest;
import com.woori.wooriduri.regist.service.OnboardingRequestService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/platform-onboarding/requests")
public class OnboardingRequestController {
    private final OnboardingRequestService service;

    public OnboardingRequestController(OnboardingRequestService service) {
        this.service = service;
    }

    @GetMapping
    public OnboardingRequestListResponse list(@RequestParam(defaultValue = "OPEN") String status,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return service.list(status, page, size);
    }

    @PutMapping("/{id}")
    public Map<String, String> update(HttpServletRequest request, @PathVariable long id,
                                      @RequestBody OnboardingStatusRequest body) {
        if (!(request.getUserPrincipal() instanceof LoginPrincipal principal))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        service.updateStatus(id, body, principal.userId());
        return Map.of("status", body.status());
    }
}
