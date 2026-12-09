/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 업종 템플릿 초안과 담당자가 추가한 수취 대상의 저장값을 검증합니다.
 */
/**
 * 담당자: 최윤하
 * 날짜: 2026-12-08
 * 기능: 저장된 정책의 근거 요약을 법령별 조회 응답에 다시 구성합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.repository.LawRepository;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class IndustryTemplateDraftUpdateService {
    private final IndustryTemplateRepository templates;
    private final ObjectMapper mapper;
    private final IndustryRepository industries;
    private final IndustryTemplateWriter writer;
    private final LawRepository laws;

    public IndustryTemplateDraftUpdateService(IndustryTemplateRepository templates, ObjectMapper mapper, IndustryRepository industries, IndustryTemplateWriter writer, LawRepository laws) {
        this.templates = templates;
        this.mapper = mapper;
        this.industries = industries;
        this.writer = writer;
        this.laws = laws;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 선택된 수취 대상 코드가 초안 후보에 있는지 확인하고 정책을 저장합니다.
     */
    @Transactional
    public void save(long templateId, JsonNode body) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초안을 찾을 수 없습니다."));
        if (!"DRAFT".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "초안 상태에서만 수정할 수 있습니다.");
        validateAndApply(template, body);
        templates.save(template);
    }

    private void validateAndApply(IndustryTemplate template, JsonNode body) {
        if (body == null || !body.isObject()
                || !body.path("recipients").isObject() || !body.path("fee_policy").isObject()
                || !body.path("confirm_rule").isObject() || !body.path("settlement_cycle").isObject()
                || !body.path("refund_policy").isObject() || !body.path("custom_fields").isArray())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "초안 항목 형식을 확인해 주세요.");
        var recipients = body.get("recipients");
        if (!recipients.path("selected").isArray() || !recipients.path("options").isArray()
                || !recipients.path("option_details").isArray())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수취 대상 형식을 확인해 주세요.");
        var availableCodes = new java.util.HashSet<String>();
        for (var detail : recipients.path("option_details")) {
            String code = detail.path("code").asText();
            String label = detail.path("label").asText();
            if (code.isBlank() || label.isBlank() || !availableCodes.add(code))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수취 대상 후보를 확인해 주세요.");
        }
        for (var selected : recipients.path("selected")) {
            String code = selected.asText();
            if (!availableCodes.contains(code))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수취 대상 코드가 올바르지 않습니다.");
        }
        template.setRecipients(mapper.writeValueAsString(recipients));
        template.setFeePolicy(mapper.writeValueAsString(body.get("fee_policy")));
        template.setConfirmRule(mapper.writeValueAsString(body.get("confirm_rule")));
        template.setSettlementCycle(mapper.writeValueAsString(body.get("settlement_cycle")));
        template.setRefundPolicy(mapper.writeValueAsString(body.get("refund_policy")));
        template.setCustomFields(mapper.writeValueAsString(body.get("custom_fields")));
    }

    @Transactional
    public void requestReview(long templateId) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초안을 찾을 수 없습니다."));
        if (!"DRAFT".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "초안 상태에서만 승인 요청할 수 있습니다.");
        template.setStatus("IN_REVIEW");
        templates.save(template);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 검토 요청 시 검증된 AI 초안을 최초 저장하고 상태를 검토 중으로 설정합니다.
     */
    @Transactional
    public Map<String, Object> submit(JsonNode body) {
        long industryId = body == null ? -1 : body.path("industry_id").asLong(-1);
        String version = body == null ? "" : body.path("version").asText("");
        var industryNode = body == null ? mapper.createObjectNode() : body.path("industry");
        if (version.isBlank() || version.length() > 64
                || !(version.startsWith("AI-") || version.matches("[A-Z]{3}-PAYMENT-V\\d+"))
                || industryNode.path("industry_id").asLong(-1) != industryId
                || industryNode.path("industry_code").asText("").isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "업종 또는 초안 버전을 확인해 주세요.");
        if (templates.existsByIndustryIdAndVersion(industryId, version))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 승인 요청한 초안입니다.");
        var template = new IndustryTemplate();
        template.setIndustryId(industryId);
        template.setVersion(version);
        validateAndApply(template, body);
        template.setLawRefs(mapper.writeValueAsString(body.path("law_refs")));
        template.setStatus("IN_REVIEW");
        var requested = new Industry();
        requested.setIndustryId(industryId);
        requested.setIndustryCode(industryNode.path("industry_code").asText());
        requested.setIndustryName(industryNode.path("industry_name").asText());
        requested.setIsActive(true);
        var saved = writer.save(requested, template);
        return Map.of("template_id", saved.getTemplateId(), "status", saved.getStatus());
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 반려된 업종 템플릿의 수정값을 저장하고 다시 검토 중으로 전환합니다.
     */
    @Transactional
    public Map<String, Object> resubmit(long templateId, JsonNode body) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "템플릿을 찾을 수 없습니다."));
        if (!"REJECTED".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "반려된 템플릿만 재승인 요청할 수 있습니다.");
        validateAndApply(template, body);
        template.setStatus("IN_REVIEW");
        template.setRejectionReason(null);
        template.setApprovedBy(null);
        template.setApprovedAt(null);
        return asResponse(templates.saveAndFlush(template));
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: DB에 저장된 업종 템플릿을 화면 조회 형식으로 반환합니다.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        return templates.findAll().stream()
                .filter(template -> java.util.Set.of("DRAFT", "IN_REVIEW", "APPROVED", "REJECTED")
                        .contains(template.getStatus()))
                .map(this::asResponse).toList();
    }

    // 담당자: 최종관 / 날짜: 2026-12-05 / 기능: 비어 있을 수 있는 JSON 칸(refund_policy 등)이 NULL이면 목록 조회 전체가 500으로 실패하던 문제를 고쳐, NULL은 JSON null로 응답합니다.
    // 담당자: 최윤하 / 날짜: 2026-12-08 / 기능: 저장된 정책에서 인용 법령의 요약을 복원합니다.
    private Map<String, Object> asResponse(IndustryTemplate template) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("template_id", template.getTemplateId());
        result.put("industry_id", template.getIndustryId());
        result.put("version", template.getVersion());
        result.put("status", template.getStatus());
        result.put("approved_by", template.getApprovedBy());
        result.put("approved_at", template.getApprovedAt());
        result.put("rejection_reason", template.getRejectionReason());
        var recipients = json(template.getRecipients());
        result.put("recipients", recipients);
        var feePolicy = json(template.getFeePolicy());
        result.put("fee_policy", feePolicy);
        var confirmRule = json(template.getConfirmRule());
        result.put("confirm_rule", confirmRule);
        var settlementCycle = json(template.getSettlementCycle());
        result.put("settlement_cycle", settlementCycle);
        var refundPolicy = json(template.getRefundPolicy());
        result.put("refund_policy", refundPolicy);
        var customFields = json(template.getCustomFields());
        result.put("custom_fields", customFields);
        var lawRefs = json(template.getLawRefs());
        result.put("law_refs", lawRefs);
        industries.findById(template.getIndustryId()).ifPresent(industry -> result.put("industry", Map.of(
                "industry_id", industry.getIndustryId(), "industry_code", industry.getIndustryCode(),
                "industry_name", industry.getIndustryName(), "is_active", industry.getIsActive())));
        var citedIds = new java.util.LinkedHashSet<Long>();
        var evidenceSummaries = LawEvidenceSummaries.collect(recipients, feePolicy, confirmRule,
                settlementCycle, refundPolicy, customFields);
        for (var ref : lawRefs)
            if (ref.path("law_id").canConvertToLong()) citedIds.add(ref.path("law_id").longValue());
        result.put("laws", laws.findAllById(citedIds).stream().map(law -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("law_id", law.getLawId()); item.put("category", law.getCategory());
            item.put("law_type", law.getLawType()); item.put("law_name", law.getLawName());
            item.put("provision", law.getProvision()); item.put("version_label", law.getVersionLabel());
            item.put("effective_from", law.getEffectiveFrom()); item.put("verified_at", law.getVerifiedAt());
            item.put("source_text", law.getSourceText()); item.put("source_url", law.getSourceUrl());
            var summary = evidenceSummaries.get(law.getLawId());
            if (summary != null) item.put("summary", summary);
            return item;
        }).toList());
        return result;
    }

    // 담당자: 최종관 / 날짜: 2026-12-05 / 기능: DB의 JSON 문자열을 읽고, NULL이면 예외 대신 JSON null을 돌려줍니다.
    private tools.jackson.databind.JsonNode json(String value) {
        return value == null ? tools.jackson.databind.node.NullNode.getInstance() : mapper.readTree(value);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> approved(long templateId) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "템플릿을 찾을 수 없습니다."));
        if (!"APPROVED".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "승인된 업종 템플릿만 사용할 수 있습니다.");
        return asResponse(template);
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 승인 담당자가 등록된 업종 템플릿의 정책을 직접 수정합니다.
     */
    @Transactional
    public Map<String, Object> updateRegistered(long templateId, JsonNode body) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "템플릿을 찾을 수 없습니다."));
        long reviewerId = body == null ? -1 : body.path("reviewer_id").asLong(-1);
        if (reviewerId <= 0 || !"APPROVED".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "승인된 템플릿만 수정할 수 있습니다.");
        validateAndApply(template, body);
        if (!body.path("law_refs").isArray())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "법령 참조 형식을 확인해 주세요.");
        template.setLawRefs(mapper.writeValueAsString(body.get("law_refs")));
        if ("APPROVED".equals(template.getStatus())) {
            template.setApprovedBy(reviewerId);
            template.setApprovedAt(LocalDateTime.now());
        }
        return asResponse(templates.saveAndFlush(template));
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 승인 담당자가 등록된 업종 템플릿을 DB에서 삭제합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 행을 지우지 않고 DELETED 상태로 바꿔 기록을 남기며, 쓰는 플랫폼 템플릿이 있으면 이유를 알려 주고 막습니다.
     */
    @Transactional
    public void deleteRegistered(long templateId, Long reviewerId) {
        if (reviewerId == null || reviewerId <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "담당자를 확인해 주세요.");
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "템플릿을 찾을 수 없습니다."));
        if (!"APPROVED".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "승인된 템플릿만 삭제할 수 있습니다.");
        long inUse = templates.countPlatformTemplatesUsing(templateId);
        if (inUse > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "이 업종 템플릿을 쓰는 플랫폼 템플릿이 " + inUse + "개 있어 삭제할 수 없습니다.");
        // 승인자·승인일은 그대로 두어 "누가 승인했던 템플릿인지" 기록을 보존합니다.
        template.setStatus("DELETED");
        templates.saveAndFlush(template);
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 검토 중인 템플릿만 승인 또는 반려하고 처리 결과를 기록합니다.
     */
    @Transactional
    public Map<String, Object> decide(long templateId, boolean approve, Long reviewerId, String reason) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "템플릿을 찾을 수 없습니다."));
        if (!"IN_REVIEW".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "검토 중인 템플릿만 처리할 수 있습니다.");
        if (reviewerId == null || reviewerId <= 0 || (!approve && (reason == null || reason.isBlank())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "승인자 또는 반려 사유를 확인해 주세요.");
        template.setStatus(approve ? "APPROVED" : "REJECTED");
        template.setApprovedBy(approve ? reviewerId : null);
        template.setApprovedAt(approve ? LocalDateTime.now() : null);
        template.setRejectionReason(approve ? null : reason.trim());
        templates.save(template);
        return asResponse(template);
    }
}
