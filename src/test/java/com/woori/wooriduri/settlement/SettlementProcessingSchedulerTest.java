/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 자동 정산의 기동·예약 호출과 실패 후 재실행을 검증합니다.
 */
package com.woori.wooriduri.settlement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.woori.wooriduri.settlement.service.SettlementPipelineService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SettlementProcessingSchedulerTest {
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 기동 중 실패해도 다음 예약 실행이 정산 처리를 다시 호출합니다.
     */
    @Test void retriesAfterStartupFailure() {
        var pipeline = mock(SettlementPipelineService.class);
        when(pipeline.processPending()).thenThrow(new IllegalStateException("test failure")).thenReturn(true);
        var scheduler = new SettlementProcessingScheduler(pipeline);
        assertDoesNotThrow(scheduler::onStartup);
        assertDoesNotThrow(scheduler::onSchedule);
        verify(pipeline, times(2)).processPending();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 기본 자동 실행과 명시적 비활성화 설정을 확인합니다.
     */
    @Test void enablesByDefaultAndSupportsDisabling() {
        var context = new ApplicationContextRunner()
            .withBean(SettlementPipelineService.class, () -> mock(SettlementPipelineService.class))
            .withUserConfiguration(SettlementProcessingScheduler.class);
        context.run(app -> assertEquals(1, app.getBeansOfType(SettlementProcessingScheduler.class).size()));
        context.withPropertyValues("app.settlement.auto-processing.enabled=false")
            .run(app -> assertTrue(app.getBeansOfType(SettlementProcessingScheduler.class).isEmpty()));
    }
}
