/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 플랫폼 등록 API의 업무 거절이 원인에 DB 오류를 품고 있어도 503이 아닌 정한 상태·문구로 응답되는지 검증합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.woori.wooriduri.regist.service.ContractReviewService;
import com.woori.wooriduri.regist.service.PlatformRegistrationLookupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PlatformRegistrationErrorResponseTest {
    private final PlatformRegistrationLookupService lookup = mock(PlatformRegistrationLookupService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new PlatformRegistrationController(lookup, mock(ContractReviewService.class)))
                .setControllerAdvice(new ContractReviewErrorHandler()).build();
    }

    @Test void keepsBadRequestWhenCauseIsDatabaseLookup() throws Exception {
        when(lookup.submitTemplate(any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "플랫폼 템플릿 저장값을 확인해 주세요.", new EmptyResultDataAccessException(1)));
        mvc.perform(post("/api/v1/platform-registration/templates/request-review")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("플랫폼 템플릿 저장값을 확인해 주세요."));
    }

    @Test void keepsConflictForDuplicateVersion() throws Exception {
        when(lookup.submitTemplate(any())).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                "이미 등록된 플랫폼 템플릿 버전입니다.", new DuplicateKeyException("dup")));
        mvc.perform(post("/api/v1/platform-registration/templates/request-review")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("이미 등록된 플랫폼 템플릿 버전입니다."));
    }
}
