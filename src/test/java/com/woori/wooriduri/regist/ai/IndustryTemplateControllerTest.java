/**
 * 담당자: kimsua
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
    @BeforeEach void setup() {
        mvc=MockMvcBuilders.standaloneSetup(new IndustryTemplateController(service))
                .setControllerAdvice(new GenerationErrorHandler()).build();
    }
    @ParameterizedTest @ValueSource(strings={"industry_name","industryName"})
    void returns201(String name) throws Exception {
        when(service.generate("숙박")).thenReturn(Map.of("template_id",1,"status","DRAFT"));
        mvc.perform(post("/api/v1/industry-templates/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\""+name+"\":\"숙박\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"));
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
}
