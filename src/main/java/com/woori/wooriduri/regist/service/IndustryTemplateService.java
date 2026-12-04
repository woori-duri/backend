/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 검증된 AI 응답과 법령 요약을 검토용 템플릿 초안으로 구성합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.client.ClaudeClient;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.service.*;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.service.LawService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class IndustryTemplateService {
    private record IndustryDefinition(long id, String code) { }
    private static final Map<String, IndustryDefinition> SUPPORTED_INDUSTRIES = Map.of(
            "항공", new IndustryDefinition(1, "AIR"),
            "의약품", new IndustryDefinition(2, "PHM"),
            "숙박", new IndustryDefinition(3, "ACC"),
            "문화·공연", new IndustryDefinition(4, "PRF"),
            "여행", new IndustryDefinition(5, "TRV"),
            "배달", new IndustryDefinition(6, "DLV"));
    private final IndustryRepository industries;
    private final LawService laws;
    private final PromptBuilder prompts;
    private final ClaudeClient claude;
    private final TemplateSchema schema;
    private final AiResponseValidator validator;
    private final IndustryDraftDefaults defaults;
    private final ObjectMapper mapper;
    private final IndustryTemplateRepository templates;
    public IndustryTemplateService(IndustryRepository industries, LawService laws, PromptBuilder prompts,
            ClaudeClient claude, TemplateSchema schema, AiResponseValidator validator,
            IndustryDraftDefaults defaults, ObjectMapper mapper, IndustryTemplateRepository templates) {
        this.industries = industries; this.laws = laws; this.prompts = prompts; this.claude = claude;
        this.schema = schema; this.validator = validator; this.defaults = defaults; this.mapper = mapper;
        this.templates = templates;
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: 활성 업종의 법령과 AI 응답을 검증하고 검토용 템플릿 초안을 생성합니다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Map<String, Object> generate(String name) {
        return generate(name, "");
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 업종과 자연어 거래 설명으로 법령 기반 초안을 생성합니다.
     */
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-02
     * 기능: 저장된 동일 업종 템플릿의 최대 버전을 조회해 다음 순번의 검토 초안을 생성합니다.
     */
    public Map<String, Object> generate(String name, String description) {
        if (name == null || name.isBlank() || name.trim().length() > 100)
            throw new GenerationException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "업종명은 1~100자로 입력해주세요.");
        String industryName = name.trim();
        IndustryDefinition definition = SUPPORTED_INDUSTRIES.get(industryName);
        if (definition == null)
            throw new GenerationException("INDUSTRY_NOT_SUPPORTED", HttpStatus.BAD_REQUEST, "팀 공통 업종 목록에 없는 업종입니다.");
        Industry industry = industries.findByIndustryCode(definition.code())
                .orElseThrow(() -> new GenerationException("INDUSTRY_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "등록된 업종을 찾을 수 없습니다."));
        if (industry.getIndustryId() != definition.id() || !industryName.equals(industry.getIndustryName())
                || !Boolean.TRUE.equals(industry.getIsActive()))
            throw new GenerationException("INDUSTRY_CONFLICT", HttpStatus.CONFLICT, "업종 코드의 이름 또는 활성 상태가 팀 공통 마스터와 다릅니다.");
        java.util.List<com.woori.wooriduri.regist.entity.Law> sources;
        try { sources = laws.getLawsByIndustryCode(industry.getIndustryCode()); }
        catch (IllegalArgumentException e) {
            throw new GenerationException("INDUSTRY_NOT_FOUND", HttpStatus.NOT_FOUND, "등록된 활성 업종이 없습니다.");
        } catch (IllegalStateException e) {
            throw new GenerationException("LAW_DATA_INSUFFICIENT", HttpStatus.UNPROCESSABLE_ENTITY,
                    "검증된 업종 법령이 부족하여 초안을 생성할 수 없습니다.");
        }
        var draft = validator.validate(
                claude.generate(
                        prompts.build(industry, sources, description),
                        schema.forEvents(prompts.allowedEvents(industry.getIndustryCode()))),
                sources, industry.getIndustryCode(), true);
        defaults.apply(draft, industry.getIndustryCode());
        String versionPrefix = definition.code() + "-PAYMENT-V";
        int nextVersion = templates.findByIndustryId(industry.getIndustryId())
                .stream()
                .map(IndustryTemplate::getVersion)
                .filter(existing -> existing.startsWith(versionPrefix))
                .map(existing -> existing.substring(versionPrefix.length()))
                .filter(suffix -> suffix.matches("\\d+"))
                .mapToInt(suffix -> {
                    try { return Integer.parseInt(suffix); }
                    catch (NumberFormatException ignored) { return 0; }
                })
                .max().orElse(0) + 1;
        String version = versionPrefix + nextVersion;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("industry_id", industry.getIndustryId());
        result.put("version", version); result.put("status", "DRAFT");
        result.put("approved_by", null); result.put("approved_at", null); result.put("rejection_reason", null);
        result.put("recipients", draft.recipients()); result.put("fee_policy", draft.fee_policy());
        result.put("confirm_rule", draft.confirm_rule()); result.put("settlement_cycle", draft.settlement_cycle());
        result.put("refund_policy", draft.refund_policy()); result.put("custom_fields", draft.custom_fields());
        result.put("law_refs", draft.law_refs());
        result.put("industry", Map.of("industry_id", industry.getIndustryId(), "industry_code", industry.getIndustryCode(),
                "industry_name", industry.getIndustryName(), "is_active", industry.getIsActive()));
        Map<Long, String> evidenceSummaries = new LinkedHashMap<>();
        collectEvidenceSummaries(draft.recipients(), evidenceSummaries);
        collectEvidenceSummaries(draft.fee_policy(), evidenceSummaries);
        collectEvidenceSummaries(draft.confirm_rule(), evidenceSummaries);
        collectEvidenceSummaries(draft.settlement_cycle(), evidenceSummaries);
        collectEvidenceSummaries(draft.refund_policy(), evidenceSummaries);
        collectEvidenceSummaries(draft.custom_fields(), evidenceSummaries);
        var citedIds = new java.util.LinkedHashSet<Long>();
        for (var ref : draft.law_refs()) if (ref.path("law_id").canConvertToLong()) citedIds.add(ref.path("law_id").longValue());
        result.put("laws", sources.stream().filter(law -> citedIds.contains(law.getLawId())).map(law -> {
            Map<String, Object> lawResult = new LinkedHashMap<>();
            lawResult.put("law_id", law.getLawId());
            lawResult.put("category", law.getCategory());
            lawResult.put("law_type", law.getLawType());
            lawResult.put("law_name", law.getLawName());
            lawResult.put("provision", law.getProvision());
            lawResult.put("version_label", law.getVersionLabel());
            lawResult.put("effective_from", law.getEffectiveFrom());
            lawResult.put("source_text", law.getSourceText());
            lawResult.put("summary", evidenceSummaries.getOrDefault(law.getLawId(), law.getProvision()));
            lawResult.put("detail", evidenceSummaries.getOrDefault(law.getLawId(), law.getProvision()));
            lawResult.put("source_url", law.getSourceUrl());
            lawResult.put("verified_at", law.getVerifiedAt());
            return lawResult;
        }).toList());
        result.put("needs_review", true);
        return result;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 각 항목의 최소 근거 요약을 법령 ID별 화면 표시 데이터로 모읍니다.
     */
    private void collectEvidenceSummaries(tools.jackson.databind.JsonNode node, Map<Long, String> summaries) {
        if (node == null) return;
        if (node.isObject()) {
            var basis = node.path("basis");
            String summary = basis.path("summary").asText("").trim();
            if (!summary.isBlank() && basis.path("law_ids").isArray()) {
                for (var id : basis.path("law_ids")) {
                    if (id.canConvertToLong()) summaries.putIfAbsent(id.longValue(), summary);
                }
            }
            node.properties().forEach(entry -> collectEvidenceSummaries(entry.getValue(), summaries));
        } else if (node.isArray()) {
            node.forEach(item -> collectEvidenceSummaries(item, summaries));
        }
    }
}

