/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 모의 PG 일일 마감이 마감 시각 기준으로 놓친 날짜를 제한된 기간 안에서 따라잡는지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import com.woori.wooriduri.external.service.MockPgSettlementService;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MockPgSettlementSchedulerTest {
    private static final String CRON = "0 0 5 * * *";
    private final MockPgSettlementService service = mock(MockPgSettlementService.class);

    private MockPgSettlementScheduler at(String utcInstant) {
        when(service.settle(any())).thenReturn(new MockPgSettlementService.SettlementResult(0, 0, BigDecimal.ZERO, 0));
        return new MockPgSettlementScheduler(service, CRON, 7, Clock.fixed(Instant.parse(utcInstant), ZoneOffset.UTC));
    }

    @Test
    void afterCloseTimeIncludesYesterdayAndCatchesUpMissedDays() {
        // KST 2026-06-04 05:20 (서버가 05:00 마감을 놓치고 늦게 켜짐) → 6/3까지 대상, 7일 전 5/28부터
        var scheduler = at("2026-06-03T20:20:00Z");
        when(service.unsettledDays(LocalDate.of(2026, 5, 28), LocalDate.of(2026, 6, 4)))
            .thenReturn(List.of(LocalDate.of(2026, 6, 2), LocalDate.of(2026, 6, 3)));

        scheduler.settleClosedDays();

        verify(service).settle(LocalDate.of(2026, 6, 2));
        verify(service).settle(LocalDate.of(2026, 6, 3));
    }

    @Test
    void beforeCloseTimeDoesNotCloseYesterdayEarly() {
        // KST 2026-06-04 02:00 → 오늘 05:00 마감 전이므로 마지막 마감은 6/3 05:00, 대상은 6/2까지
        var scheduler = at("2026-06-03T17:00:00Z");
        when(service.unsettledDays(LocalDate.of(2026, 5, 27), LocalDate.of(2026, 6, 3))).thenReturn(List.of());

        scheduler.settleClosedDays();

        verify(service).unsettledDays(LocalDate.of(2026, 5, 27), LocalDate.of(2026, 6, 3));
        verify(service, never()).settle(any());
    }

    @Test
    void failedDayDoesNotStopLaterDays() {
        var scheduler = at("2026-06-03T20:20:00Z");
        when(service.unsettledDays(any(), any()))
            .thenReturn(List.of(LocalDate.of(2026, 6, 2), LocalDate.of(2026, 6, 3)));
        when(service.settle(LocalDate.of(2026, 6, 2))).thenThrow(new IllegalStateException("원천 조회 실패"));

        scheduler.settleClosedDays();

        verify(service).settle(LocalDate.of(2026, 6, 3));
    }
}
