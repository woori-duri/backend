/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 시연 버튼 API가 PG 마감·대외계 수집·정산·지급 결과를 JSON으로 돌려주고 입력 오류와 중복 실행을 400·409로 응답하는지 검증합니다.
 */
package com.woori.wooriduri.external.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

import com.woori.wooriduri.external.dto.CollectStepResponse;
import com.woori.wooriduri.external.dto.DemoPayoutResponse;
import com.woori.wooriduri.external.dto.DemoSettleResponse;
import com.woori.wooriduri.external.dto.ExternalCollectResponse;
import com.woori.wooriduri.external.service.DemoFlowService;
import com.woori.wooriduri.external.service.DemoRuleException;
import com.woori.wooriduri.external.service.DemoSettlementService;
import com.woori.wooriduri.external.service.ExternalDailyImportService;
import com.woori.wooriduri.external.service.ExternalJobBusyException;
import com.woori.wooriduri.external.service.MockPgSettlementService;
import com.woori.wooriduri.external.service.MockPgSettlementService.BatchSummary;
import com.woori.wooriduri.external.service.MockPgSettlementService.SettlementResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DemoCloseControllerTest {
    private final MockPgSettlementService mockPg = mock(MockPgSettlementService.class);
    private final ExternalDailyImportService daily = mock(ExternalDailyImportService.class);
    private final DemoFlowService flow = mock(DemoFlowService.class);
    private final DemoSettlementService settlement = mock(DemoSettlementService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DemoCloseController(mockPg, daily, flow, null, settlement)).build();

    @BeforeEach
    void runActionDirectly() {
        // 순서 검사와 서버 간 잠금은 DemoFlowIntegrationTest에서 실제 DB로 검증한다.
        when(flow.run(any(), any(), any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(2).get());
    }

    @Test
    void closesPgDayAndReturnsBatches() throws Exception {
        when(mockPg.settle(LocalDate.of(2026, 12, 4))).thenReturn(new SettlementResult(1, 3, new BigDecimal("412000"), 0,
            List.of(new BatchSummary("PGB-20261204-PG-002-MID-DLV-001", "PLT-DLV-001", 3, new BigDecimal("412000")))));

        mvc.perform(post("/api/demo/pg-close").contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-12-04\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.date").value("2026-12-04"))
            .andExpect(jsonPath("$.batches").value(1))
            .andExpect(jsonPath("$.amount").value("412000"))
            .andExpect(jsonPath("$.items[0].batchId").value("PGB-20261204-PG-002-MID-DLV-001"))
            .andExpect(jsonPath("$.items[0].payments").value(3));
    }

    @Test
    void startIsRejectedWhenAutomaticRunIsOn() throws Exception {
        when(flow.start(any())).thenThrow(new DemoRuleException("DEMO_DISABLED", "자동 실행 중"));
        mvc.perform(post("/api/demo/start").contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-12-01\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("DEMO_DISABLED"));
    }

    @Test
    void missingDateIsBadRequest() throws Exception {
        mvc.perform(post("/api/demo/pg-close").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void collectsWithGivenKoreanTime() throws Exception {
        var asOf = LocalDateTime.of(2026, 12, 5, 5, 10);
        when(daily.collect(asOf)).thenReturn(new ExternalCollectResponse(asOf,
            List.of(CollectStepResponse.ok("PG_REMITTANCE", 3L, "계정계 신규 입금 3, 처리 불가 0")), 3));

        mvc.perform(post("/api/demo/external-collect").contentType(MediaType.APPLICATION_JSON)
                .content("{\"asOf\":\"2026-12-05T05:10:00\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.steps[0].step").value("PG_REMITTANCE"))
            .andExpect(jsonPath("$.steps[0].count").value(3))
            .andExpect(jsonPath("$.readyBatches").value(3));
        verify(daily).collect(asOf);
    }

    @Test
    void settlesAndPaysSelectedDay() throws Exception {
        var day = LocalDate.of(2026, 12, 1);
        when(settlement.settle(day)).thenReturn(new DemoSettleResponse(day, 5, 4, 3, 1));
        when(settlement.pay(day)).thenReturn(new DemoPayoutResponse(day, 6, "412000", 0));

        mvc.perform(post("/api/demo/settle").contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-12-01\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.approved").value(3));
        mvc.perform(post("/api/demo/payout").contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-12-01\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.amount").value("412000"));
        mvc.perform(post("/api/demo/payout").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void secondPressWhileRunningIsConflict() throws Exception {
        when(mockPg.settle(LocalDate.of(2026, 12, 4))).thenThrow(new ExternalJobBusyException("모의 PG 마감"));

        mvc.perform(post("/api/demo/pg-close").contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-12-04\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ALREADY_RUNNING"));
    }
}
