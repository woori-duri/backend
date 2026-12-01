/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 활성 업종을 재확인하고 등록 템플릿을 짧은 트랜잭션으로 저장합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.regist.exception.GenerationException;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;

@Service
public class IndustryTemplateWriter {
    private final IndustryTemplateRepository templates;
    private final IndustryRepository industries;
    private final JdbcTemplate bankJdbc;
    public IndustryTemplateWriter(IndustryTemplateRepository templates, IndustryRepository industries,
                                  @Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc) {
        this.templates = templates; this.industries = industries; this.bankJdbc = bankJdbc;
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: 저장 직전 업종 활성 상태를 확인하고 등록 템플릿을 트랜잭션으로 저장합니다.
     */
    @Transactional
    public IndustryTemplate save(IndustryTemplate template) {
        var industry = industries.findById(template.getIndustryId());
        if (industry.isEmpty() || !Boolean.TRUE.equals(industry.get().getIsActive()))
            throw new GenerationException("INDUSTRY_NOT_FOUND", HttpStatus.NOT_FOUND, "활성 업종을 찾을 수 없습니다.");
        return templates.saveAndFlush(template);
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-11-30
     * 기능: AI 초안 검증이 끝난 업종만 팀 공통 ID로 생성하고 템플릿과 함께 저장합니다.
     */
    @Transactional
    public IndustryTemplate save(Industry requested, IndustryTemplate template) {
        Industry industry = industries.findByIndustryCode(requested.getIndustryCode()).orElseGet(() -> {
            if (industries.existsById(requested.getIndustryId()))
                throw new GenerationException("INDUSTRY_ID_CONFLICT", HttpStatus.CONFLICT,
                        "팀 공통 업종 ID가 다른 업종에 사용 중입니다.");
            // Team master IDs are assigned explicitly; JPA IDENTITY merge treats a missing ID as detached.
            bankJdbc.update("INSERT INTO industry (industry_id, industry_code, industry_name, is_active) VALUES (?, ?, ?, ?)",
                    requested.getIndustryId(), requested.getIndustryCode(), requested.getIndustryName(),
                    requested.getIsActive());
            return industries.findByIndustryCode(requested.getIndustryCode())
                    .orElseThrow(() -> new GenerationException("INDUSTRY_NOT_FOUND", HttpStatus.NOT_FOUND,
                            "생성한 업종을 다시 조회할 수 없습니다."));
        });
        if (!Boolean.TRUE.equals(industry.getIsActive())
                || !industry.getIndustryId().equals(requested.getIndustryId())
                || !industry.getIndustryName().equals(requested.getIndustryName()))
            throw new GenerationException("INDUSTRY_CONFLICT", HttpStatus.CONFLICT,
                    "팀 공통 업종 ID, 코드 또는 이름이 기존 데이터와 다릅니다.");
        template.setIndustryId(industry.getIndustryId());
        return templates.saveAndFlush(template);
    }
}
