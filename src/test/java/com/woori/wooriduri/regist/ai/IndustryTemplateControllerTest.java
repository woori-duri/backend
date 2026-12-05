/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 IndustryTemplateControllerTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.controller.*;
import com.woori.wooriduri.regist.service.IndustryTemplateService;
import com.woori.wooriduri.regist.exception.GenerationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class IndustryTemplateControllerTest {
    private final IndustryTemplateService service=mock(IndustryTemplateService.class);
    private MockMvc mvc;
    private final com.woori.wooriduri.regist.service.IndustryTemplateDraftUpdateService updates =
            mock(com.woori.wooriduri.regist.service.IndustryTemplateDraftUpdateService.class);
    @BeforeEach void setup() {
        mvc=MockMvcBuilders.standaloneSetup(new IndustryTemplateController(service,
                mock(com.woori.wooriduri.regist.service.RecipientSelectionService.class),
                updates))
                .setControllerAdvice(new GenerationErrorHandler()).build();
    }
    @ParameterizedTest @ValueSource(strings={"industry_name","industryName"})
    void returns201(String name) throws Exception {
        when(service.generate("숙박")).thenReturn(Map.of("version","AI-test","status","DRAFT"));
        mvc.perform(post("/api/v1/industry-templates/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\""+name+"\":\"숙박\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.template_id").doesNotExist());
    }
    @ParameterizedTest @ValueSource(strings={"{}","{\"industry_name\":\" \"}","null","broken"})
    void rejectsBadRequest(String json) throws Exception {
        mvc.perform(post("/api/v1/industry-templates/generate").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(service);
    }
    @Test void returnsDistinctLawError() throws Exception {
        when(service.generate("숙박")).thenThrow(new GenerationException("LAW_DATA_INSUFFICIENT",HttpStatus.UNPROCESSABLE_ENTITY,"법령 부족"));
        mvc.perform(post("/api/v1/industry-templates/generate").contentType(MediaType.APPLICATION_JSON).content("{\"industry_name\":\"숙박\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("LAW_DATA_INSUFFICIENT"));
    }
    @Test void submitsReviewAndApprovesThroughApi() throws Exception {
        when(updates.submit(any())).thenReturn(Map.of("template_id", 7, "status", "IN_REVIEW"));
        mvc.perform(post("/api/v1/industry-templates/request-review")
                .contentType(MediaType.APPLICATION_JSON).content("{\"industry_id\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"));
        when(updates.decide(7, true, 2L, null)).thenReturn(Map.of("template_id", 7, "status", "APPROVED"));
        mvc.perform(post("/api/v1/industry-templates/7/approve")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reviewer_id\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 업무 거절(409)이 500 "초안 생성 실패"로 바뀌지 않고 정한 상태·문구 그대로 응답되는지 확인합니다.
     */
    @Test void keepsBusinessRejectionStatusAndMessage() throws Exception {
        doThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "이 업종 템플릿을 쓰는 플랫폼 템플릿이 1개 있어 삭제할 수 없습니다."))
                .when(updates).deleteRegistered(218, 2L);
        mvc.perform(delete("/api/v1/industry-templates/218")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reviewer_id\":2}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("이 업종 템플릿을 쓰는 플랫폼 템플릿이 1개 있어 삭제할 수 없습니다."));
    }
}
