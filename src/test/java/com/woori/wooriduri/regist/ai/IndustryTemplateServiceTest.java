/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 검증된 AI 응답과 업종별 수수료 기본값의 저장 및 실패 차단을 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.ClaudeClient;
import com.woori.wooriduri.regist.config.ClaudeProperties;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.service.*;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.service.LawService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.http.HttpStatus;

class IndustryTemplateServiceTest {
    private final IndustryRepository industries=mock(IndustryRepository.class);
    private final LawService laws=mock(LawService.class);
    private final ClaudeClient claude=mock(ClaudeClient.class);
    private final IndustryTemplateWriter writer=mock(IndustryTemplateWriter.class);
    private final IndustryTemplateRepository templates=mock(IndustryTemplateRepository.class);
    private IndustryTemplateService service;
    @BeforeEach void setup() {
        var mapper=new ObjectMapper(); var props=new ClaudeProperties(); var schema=new TemplateSchema(mapper);
        service=new IndustryTemplateService(industries,laws,new PromptBuilder(mapper,props),claude,schema,
                new AiResponseValidator(schema,props),new IndustryDraftDefaults(),mapper,templates);
        when(industries.findByIndustryCode("ACC")).thenReturn(Optional.of(AiFixtures.industry()));
        when(laws.getLawsByIndustryCode("ACC")).thenReturn(List.of(AiFixtures.law()));
    }
    @Test void generatesNextIndustryVersionWithoutSaving() {
        when(claude.generate(anyString(),any())).thenReturn(AiFixtures.json().toString());
        var first=service.generate(" 숙박 ");
        var prior = new IndustryTemplate(); prior.setVersion("ACC-PAYMENT-V1");
        when(templates.findByIndustryId(3L)).thenReturn(List.of(prior));
        var second=service.generate("숙박");
        assertFalse(first.containsKey("template_id"));
        assertEquals("DRAFT", first.get("status"));
        assertEquals("ACC-PAYMENT-V1", first.get("version"));
        assertEquals("ACC-PAYMENT-V2", second.get("version"));
        verifyNoInteractions(writer);
    }
    @Test void failureNeverSaves() {
        when(claude.generate(anyString(),any())).thenThrow(new GenerationException("UPSTREAM",HttpStatus.BAD_GATEWAY,"failed"));
        assertThrows(GenerationException.class,()->service.generate("숙박")); verifyNoInteractions(writer);
    }
    @Test void missingMasterIndustryIsRejected() {
        when(industries.findByIndustryCode("ACC")).thenReturn(Optional.empty());
        assertEquals("INDUSTRY_NOT_FOUND",
                assertThrows(GenerationException.class, () -> service.generate("숙박")).getCode());
        verifyNoInteractions(claude, writer);
    }
    @Test void appliesExistingFallbackDefaultsWithoutSaving() {
        when(claude.generate(anyString(),any())).thenReturn(AiFixtures.pendingJson().toString());
        var result = service.generate("숙박");
        var fee = (tools.jackson.databind.JsonNode) result.get("fee_policy");
        assertEquals(10, fee.get("rate").doubleValue());
        assertEquals("DRAFT", result.get("status"));
        verifyNoInteractions(writer);
    }
    @Test void invalidJsonNeverSaves() {
        when(claude.generate(anyString(),any())).thenReturn("{}");
        assertThrows(GenerationException.class,()->service.generate("숙박")); verifyNoInteractions(writer);
    }
    @Test void missingLawsNeverCallsAiOrSaves() {
        when(laws.getLawsByIndustryCode("ACC")).thenThrow(new IllegalStateException());
        assertEquals("LAW_DATA_INSUFFICIENT",assertThrows(GenerationException.class,()->service.generate("숙박")).getCode());
        verifyNoInteractions(claude,writer);
    }
    @Test void unknownIndustryNeverCallsAi() {
        assertThrows(GenerationException.class,()->service.generate("알수없음")); verifyNoInteractions(claude,writer);
    }
    @Test void blankNeverQueriesDb() {
        assertThrows(GenerationException.class,()->service.generate(" ")); verifyNoInteractions(industries,laws,claude,writer);
    }
}

