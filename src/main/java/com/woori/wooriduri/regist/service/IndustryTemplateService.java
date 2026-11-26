/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 법령과 Gemini 응답을 검증하여 검토용 등록 템플릿 초안을 생성합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.client.GeminiClient;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.service.*;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.service.LawService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class IndustryTemplateService {
    private final IndustryRepository industries;
    private final LawService laws;
    private final PromptBuilder prompts;
    private final GeminiClient gemini;
    private final TemplateSchema schema;
    private final AiResponseValidator validator;
    private final IndustryTemplateWriter writer;
    private final ObjectMapper mapper;
    public IndustryTemplateService(IndustryRepository industries, LawService laws, PromptBuilder prompts,
            GeminiClient gemini, TemplateSchema schema, AiResponseValidator validator,
            IndustryTemplateWriter writer, ObjectMapper mapper) {
        this.industries = industries; this.laws = laws; this.prompts = prompts; this.gemini = gemini;
        this.schema = schema; this.validator = validator; this.writer = writer; this.mapper = mapper;
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: 활성 업종의 법령과 AI 응답을 검증하고 검토용 템플릿 초안을 생성합니다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Map<String, Object> generate(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 100)
            throw new GenerationException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "업종명은 1~100자로 입력해주세요.");
        var industry = industries.findByIndustryNameAndIsActiveTrue(name.trim()).orElseThrow(() ->
                new GenerationException("INDUSTRY_NOT_FOUND", HttpStatus.NOT_FOUND, "등록된 활성 업종이 없습니다."));
        java.util.List<com.woori.wooriduri.regist.entity.Law> sources;
        try { sources = laws.getLawsByIndustryName(industry.getIndustryName()); }
        catch (IllegalArgumentException e) {
            throw new GenerationException("INDUSTRY_NOT_FOUND", HttpStatus.NOT_FOUND, "등록된 활성 업종이 없습니다.");
        } catch (IllegalStateException e) {
            throw new GenerationException("LAW_DATA_INSUFFICIENT", HttpStatus.UNPROCESSABLE_ENTITY,
                    "검증된 업종 법령이 부족하여 초안을 생성할 수 없습니다.");
        }
        var draft = validator.validate(gemini.generate(prompts.build(industry, sources),
                        schema.forEvents(prompts.allowedEvents(industry.getIndustryCode()))),
                sources, industry.getIndustryCode());
        IndustryTemplate entity = new IndustryTemplate();
        entity.setIndustryId(industry.getIndustryId());
        // Random UUID version avoids shared counters and concurrent max(version)+1 races.
        entity.setVersion("AI-" + UUID.randomUUID());
        entity.setStatus("DRAFT");
        entity.setRecipients(mapper.writeValueAsString(draft.recipients()));
        entity.setFeePolicy(mapper.writeValueAsString(draft.fee_policy()));
        entity.setConfirmRule(mapper.writeValueAsString(draft.confirm_rule()));
        entity.setSettlementCycle(mapper.writeValueAsString(draft.settlement_cycle()));
        entity.setRefundPolicy(mapper.writeValueAsString(draft.refund_policy()));
        entity.setCustomFields(mapper.writeValueAsString(draft.custom_fields()));
        entity.setLawRefs(mapper.writeValueAsString(draft.law_refs()));
        IndustryTemplate saved = writer.save(entity);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("template_id", saved.getTemplateId()); result.put("industry_id", industry.getIndustryId());
        result.put("version", saved.getVersion()); result.put("status", saved.getStatus());
        result.put("approved_by", null); result.put("approved_at", null); result.put("rejection_reason", null);
        result.put("recipients", draft.recipients()); result.put("fee_policy", draft.fee_policy());
        result.put("confirm_rule", draft.confirm_rule()); result.put("settlement_cycle", draft.settlement_cycle());
        result.put("refund_policy", draft.refund_policy()); result.put("custom_fields", draft.custom_fields());
        result.put("law_refs", draft.law_refs());
        result.put("industry", Map.of("industry_id", industry.getIndustryId(), "industry_code", industry.getIndustryCode(),
                "industry_name", industry.getIndustryName(), "is_active", industry.getIsActive()));
        result.put("laws", sources.stream().map(law -> Map.of("law_id", law.getLawId(), "category", law.getCategory(),
                "law_type", law.getLawType(), "law_name", law.getLawName(), "provision", law.getProvision(),
                "version_label", law.getVersionLabel(), "effective_from", law.getEffectiveFrom(),
                "source_text", law.getSourceText(), "source_url", law.getSourceUrl(), "verified_at", law.getVerifiedAt())).toList());
        result.put("needs_review", true);
        return result;
    }
}
