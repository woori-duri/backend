/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 마감 수집 스케줄러가 현재 한국 시간으로 공용 수집 서비스를 호출하고 이미 실행 중이면 조용히 건너뛰는지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;

import com.woori.wooriduri.external.service.ExternalDailyImportService;
import com.woori.wooriduri.external.service.ExternalJobBusyException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalImportSchedulerTest {
    private final ExternalDailyImportService daily = mock(ExternalDailyImportService.class);
    private final ExternalImportScheduler scheduler = new ExternalImportScheduler(daily);

    @Test
    void callsSharedCollectionWithCurrentKoreanTime() {
        var captor = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);

        scheduler.onSchedule();

        verify(daily).collect(captor.capture());
        Duration gap = Duration.between(captor.getValue(), LocalDateTime.now(ZoneId.of("Asia/Seoul"))).abs();
        assertTrue(gap.getSeconds() < 5);
    }

    @Test
    void skipsWhenAlreadyRunning() {
        when(daily.collect(any())).thenThrow(new ExternalJobBusyException("대외계 마감 수집"));

        assertDoesNotThrow(scheduler::onStartup);
    }
}
