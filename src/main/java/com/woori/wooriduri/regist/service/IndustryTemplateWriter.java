/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 활성 업종을 재확인하고 등록 템플릿을 짧은 트랜잭션으로 저장합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.regist.exception.GenerationException;
import org.springframework.http.HttpStatus;

@Service
public class IndustryTemplateWriter {
    private final IndustryTemplateRepository templates;
    private final IndustryRepository industries;
    public IndustryTemplateWriter(IndustryTemplateRepository templates, IndustryRepository industries) {
        this.templates = templates; this.industries = industries;
    }
    /**
     * 담당자: kimsua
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
}
