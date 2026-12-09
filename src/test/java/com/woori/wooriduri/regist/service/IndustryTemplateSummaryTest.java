/**
 * 담당자: 최윤하
 * 날짜: 2026-12-08
 * 기능: 저장본 조회가 인용된 법령의 요약을 복원하고 요약이 없는 법령은 원문만 반환하는지 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.entity.Law;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.repository.LawRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IndustryTemplateSummaryTest {
    @Test
    void restoresOnlySummariesLinkedToCitedLaws() {
        var mapper = new ObjectMapper();
        var templates = mock(IndustryTemplateRepository.class);
        var laws = mock(LawRepository.class);
        var service = new IndustryTemplateDraftUpdateService(templates, mapper, mock(IndustryRepository.class),
                mock(IndustryTemplateWriter.class), laws);

        var template = new IndustryTemplate();
        template.setIndustryId(1L);
        template.setStatus("APPROVED");
        template.setLawRefs("""
                [{"law_id":91},{"law_id":92}]
                """);
        template.setFeePolicy("""
                {"basis":{"summary":"  ","law_ids":[91]}}
                """);
        template.setRefundPolicy("""
                {"groups":[{"conditions":[
                    {"basis":{"summary":" 미사용 항공권 환급 기준 ","law_ids":[91,93]}},
                    {"basis":{"reason":"초기 시드 근거 설명","law_ids":[92]}}
                ]}]}
                """);
        when(templates.findAll()).thenReturn(List.of(template));

        var summarized = new Law();
        summarized.setLawId(91L);
        var unsummarized = new Law();
        unsummarized.setLawId(92L);
        unsummarized.setSourceText("조문 원문");
        when(laws.findAllById(Set.of(91L, 92L))).thenReturn(List.of(summarized, unsummarized));

        var evidence = mapper.valueToTree(service.list().getFirst()).path("laws");
        assertEquals(2, evidence.size());
        assertEquals("미사용 항공권 환급 기준", evidence.get(0).path("summary").asText());
        assertFalse(evidence.get(1).has("summary"));
        assertEquals("조문 원문", evidence.get(1).path("source_text").asText());
    }
}
