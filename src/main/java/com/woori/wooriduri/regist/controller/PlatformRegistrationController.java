/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 플랫폼 등록 과정의 플랫폼 검색과 입점사 조회 요청을 처리합니다.
 */
package com.woori.wooriduri.regist.controller;

import java.util.List;
import java.util.Map;

import com.woori.wooriduri.regist.service.PlatformRegistrationLookupService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/platform-registration")
public class PlatformRegistrationController {
    private final PlatformRegistrationLookupService lookup;

    public PlatformRegistrationController(PlatformRegistrationLookupService lookup) {
        this.lookup = lookup;
    }

    @GetMapping("/platforms")
    public List<Map<String, Object>> platforms(
            @RequestParam String name,
            @RequestParam(required = false) String industryCode) {
        return lookup.findPlatforms(name, industryCode);
    }

    @GetMapping("/platforms/{platformId}/merchants")
    public Map<String, Object> merchants(@PathVariable String platformId) {
        return lookup.findMerchants(platformId);
    }
}
