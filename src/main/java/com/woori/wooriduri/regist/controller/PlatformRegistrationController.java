/**
 * 담당자: 김수아
 * 날짜: 2026-12-02
 * 기능: 플랫폼 등록·조회와 승인된 플랫폼 템플릿의 수정·삭제 요청을 처리합니다.
 */
package com.woori.wooriduri.regist.controller;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestBody;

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

    @GetMapping("/templates")
    public List<Map<String, Object>> templates() {
        return lookup.findSubmittedTemplates();
    }

    @PostMapping("/templates/request-review")
    public Map<String, Object> requestReview(@RequestBody Map<String, Object> draft) {
        return lookup.submitTemplate(draft);
    }

    @PutMapping("/templates/{templateId}/decision")
    public Map<String, Object> decide(@PathVariable long templateId, @RequestBody Map<String, Object> decision) {
        return lookup.decideTemplate(templateId, decision);
    }

    @PutMapping("/templates/{templateId}")
    public Map<String, Object> updateApprovedTemplate(
            @PathVariable long templateId,
            @RequestBody Map<String, Object> body) {
        return lookup.updateApprovedTemplate(templateId, body);
    }

    @DeleteMapping("/templates/{templateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteApprovedTemplate(
            @PathVariable long templateId,
            @RequestBody Map<String, Object> body) {
        lookup.deleteApprovedTemplate(templateId, body);
    }

    @GetMapping("/platforms")
    public List<Map<String, Object>> platforms(
            @RequestParam String name,
            @RequestParam(required = false) String industryCode) {
        return lookup.findPlatforms(name, industryCode);
    }

    @GetMapping("/platforms/{platformId}/merchants")
    public Map<String, Object> merchants(@PathVariable long platformId) {
        return lookup.findMerchants(platformId);
    }

    @GetMapping("/bank-platforms/merchants")
    public Map<String, Object> bankMerchants(@RequestParam String name) {
        return lookup.findMerchantsByName(name);
    }

    @GetMapping("/bank-platforms/merchants/all")
    public List<Map<String, Object>> allBankMerchants() {
        return lookup.findAllMerchants();
    }

    @GetMapping("/bank-platforms")
    public List<Map<String, Object>> bankPlatforms(@RequestParam String name) {
        return lookup.findBankPlatforms(name);
    }
}
