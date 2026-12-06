/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 업종별 등록 템플릿 초안 생성 요청을 처리합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.woori.wooriduri.regist.service.IndustryTemplateService;
import com.woori.wooriduri.regist.service.RecipientSelectionService;
import com.woori.wooriduri.regist.service.IndustryTemplateDraftUpdateService;
import tools.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.List;

@RestController
@RequestMapping("/api/v1/industry-templates")
public class IndustryTemplateController {
    private final IndustryTemplateService service;
    private final RecipientSelectionService recipientSelection;
    private final IndustryTemplateDraftUpdateService draftUpdates;
    public IndustryTemplateController(IndustryTemplateService service, RecipientSelectionService recipientSelection,
                                      IndustryTemplateDraftUpdateService draftUpdates) {
        this.service = service;
        this.recipientSelection = recipientSelection;
        this.draftUpdates = draftUpdates;
    }
    public record GenerateRequest(@NotBlank @Size(max = 100) @JsonAlias("industryName") String industry_name,
                                  @Size(max = 4000) String description) { }
    @PostMapping("/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> generate(@Valid @RequestBody GenerateRequest request) {
        return request.description() == null ? service.generate(request.industry_name())
                : service.generate(request.industry_name(), request.description());
    }
    @GetMapping
    public List<Map<String, Object>> list() {
        return draftUpdates.list();
    }
    @PostMapping("/request-review")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> submit(@RequestBody JsonNode draft) {
        return draftUpdates.submit(draft);
    }
    @PostMapping("/{templateId}/resubmit")
    public Map<String, Object> resubmit(@PathVariable long templateId, @RequestBody JsonNode draft) {
        return draftUpdates.resubmit(templateId, draft);
    }
    @GetMapping("/{templateId}/approved")
    public Map<String, Object> approved(@PathVariable long templateId) {
        return draftUpdates.approved(templateId);
    }
    @PutMapping("/{templateId}")
    public Map<String, Object> updateRegistered(@PathVariable long templateId, @RequestBody JsonNode draft) {
        return draftUpdates.updateRegistered(templateId, draft);
    }
    @DeleteMapping("/{templateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRegistered(@PathVariable long templateId, @RequestBody DecisionRequest request) {
        draftUpdates.deleteRegistered(templateId, request.reviewer_id());
    }
    public record DecisionRequest(Long reviewer_id, String reason) { }
    @PostMapping("/{templateId}/approve")
    public Map<String, Object> approve(@PathVariable long templateId, @RequestBody DecisionRequest request) {
        return draftUpdates.decide(templateId, true, request.reviewer_id(), null);
    }
    @PostMapping("/{templateId}/reject")
    public Map<String, Object> reject(@PathVariable long templateId, @RequestBody DecisionRequest request) {
        return draftUpdates.decide(templateId, false, request.reviewer_id(), request.reason());
    }
    public record RecipientSelectionRequest(List<String> selected) { }
    @PutMapping("/{templateId}/recipients")
    public Map<String, Object> saveRecipients(@PathVariable long templateId,
            @RequestBody RecipientSelectionRequest request) {
        return recipientSelection.save(templateId, request.selected());
    }
    @PutMapping("/{templateId}/draft")
    public Map<String, Object> saveDraft(@PathVariable long templateId, @RequestBody JsonNode draft) {
        draftUpdates.save(templateId, draft);
        return Map.of("template_id", templateId, "status", "DRAFT");
    }
    @PostMapping("/{templateId}/request-review")
    public Map<String, Object> requestReview(@PathVariable long templateId) {
        draftUpdates.requestReview(templateId);
        return Map.of("template_id", templateId, "status", "IN_REVIEW");
    }
}
