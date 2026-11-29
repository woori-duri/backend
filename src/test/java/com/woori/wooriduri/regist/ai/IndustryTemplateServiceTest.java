/**
 * 담당자: kimsua
 * 날짜: 2026-11-29
 * 기능: 검증된 AI 응답과 계약 정보가 필요한 초안의 저장 및 실패 차단을 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.GeminiClient;
import com.woori.wooriduri.regist.config.GeminiProperties;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.service.*;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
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
    private final GeminiClient gemini=mock(GeminiClient.class);
    private final IndustryTemplateWriter writer=mock(IndustryTemplateWriter.class);
    private IndustryTemplateService service;
    @BeforeEach void setup() {
        var mapper=new ObjectMapper(); var props=new GeminiProperties(); var schema=new TemplateSchema(mapper);
        service=new IndustryTemplateService(industries,laws,new PromptBuilder(mapper,props),gemini,schema,
                new AiResponseValidator(schema,props),writer,mapper);
        when(industries.findByIndustryNameAndIsActiveTrue("숙박")).thenReturn(Optional.of(AiFixtures.industry()));
        when(laws.getLawsByIndustryName("숙박")).thenReturn(List.of(AiFixtures.law()));
    }
    @Test void savesValidatedDraftWithUniqueVersionAndNoApproval() {
        when(gemini.generate(anyString(),any())).thenReturn(AiFixtures.json().toString());
        when(writer.save(any())).thenAnswer(inv -> { IndustryTemplate e=inv.getArgument(0);
            assertEquals("DRAFT",e.getStatus()); assertNull(e.getApprovedAt()); assertNull(e.getApprovedBy());
            assertTrue(e.getVersion().length()<=64); e.setTemplateId(100L); return e; });
        var first=service.generate(" 숙박 "); var second=service.generate("숙박");
        assertEquals(100L,first.get("template_id")); assertNotEquals(first.get("version"),second.get("version"));
        verify(writer,times(2)).save(any());
    }
    @Test void failureNeverSaves() {
        when(gemini.generate(anyString(),any())).thenThrow(new GenerationException("UPSTREAM",HttpStatus.BAD_GATEWAY,"failed"));
        assertThrows(GenerationException.class,()->service.generate("숙박")); verifyNoInteractions(writer);
    }

    /**
     * 담당자: kimsua
     * 날짜: 2026-11-29
     * 기능: 계약 정보가 필요한 값은 JSON 내부 null을 유지하여 승인되지 않은 초안으로 저장합니다.
     */
    @Test void savesPendingValuesAsJsonInsideNonNullColumns() {
        when(gemini.generate(anyString(), any())).thenReturn(AiFixtures.pendingJson().toString());
        when(writer.save(any())).thenAnswer(inv -> {
            IndustryTemplate entity = inv.getArgument(0);
            var mapper = new ObjectMapper();
            assertEquals("DRAFT", entity.getStatus());
            assertNull(entity.getApprovedBy());
            assertNull(entity.getApprovedAt());
            assertTrue(mapper.readTree(entity.getConfirmRule()).get("event").isNull());
            assertTrue(mapper.readTree(entity.getSettlementCycle()).get("payout_days").isNull());
            assertEquals("계약 정보 필요", mapper.readTree(entity.getFeePolicy()).get("basis").get("reason").asText());
            assertTrue(mapper.readTree(entity.getLawRefs()).isEmpty());
            entity.setTemplateId(101L);
            return entity;
        });
        var result = service.generate("숙박");
        assertEquals("DRAFT", result.get("status"));
        assertEquals(true, result.get("needs_review"));
        verify(writer).save(any());
    }
    @Test void invalidJsonNeverSaves() {
        when(gemini.generate(anyString(),any())).thenReturn("{}");
        assertThrows(GenerationException.class,()->service.generate("숙박")); verifyNoInteractions(writer);
    }
    @Test void missingLawsNeverCallsAiOrSaves() {
        when(laws.getLawsByIndustryName("숙박")).thenThrow(new IllegalStateException());
        assertEquals("LAW_DATA_INSUFFICIENT",assertThrows(GenerationException.class,()->service.generate("숙박")).getCode());
        verifyNoInteractions(gemini,writer);
    }
    @Test void unknownIndustryNeverCallsAi() {
        assertThrows(GenerationException.class,()->service.generate("알수없음")); verifyNoInteractions(gemini,writer);
    }
    @Test void blankNeverQueriesDb() {
        assertThrows(GenerationException.class,()->service.generate(" ")); verifyNoInteractions(industries,laws,gemini,writer);
    }
}
