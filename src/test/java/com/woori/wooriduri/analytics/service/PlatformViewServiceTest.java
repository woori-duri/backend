/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 입점사 관리·정산 명세가 소속 없는 요청을 막고, 계약 수수료율·지급 규칙 문장과 업무일별 명세 합계를 바르게 만드는지 검증합니다.
 */
package com.woori.wooriduri.analytics.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.analytics.repository.PlatformViewRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PlatformViewServiceTest {
    private final PlatformViewRepository repository = mock(PlatformViewRepository.class);
    private final DashboardRepository dashboard = mock(DashboardRepository.class);
    private final ParticipantDashboardService participant = mock(ParticipantDashboardService.class);
    private final BusinessCalendarService calendar = mock(BusinessCalendarService.class);
    private final PlatformViewService service = new PlatformViewService(repository, dashboard, participant, calendar);

    @Test
    void requestWithoutPlatformIsForbiddenAndReadsNothing() {
        assertThrows(ResponseStatusException.class, () -> service.merchants(null));
        assertThrows(ResponseStatusException.class, () -> service.statements(null));
        verify(repository, never()).merchants(anyLong());
        verify(repository, never()).paidByMerchant(anyLong(), any(), any());
    }

    @Test
    void contractTermsBecomeReadableSentence() {
        assertEquals("7%", PlatformViewService.feeRate(700));
        assertEquals("7.5%", PlatformViewService.feeRate(750));
        assertEquals("탑승 완료 후 영업일 3일 뒤 10:00 지급", PlatformViewService.payoutRule(
            "{\"day_basis\":\"BUSINESS_DAY\",\"payout_days\":3,\"payout_time\":\"10:00:00\"}",
            "{\"event\":\"FLIGHT_COMPLETED\",\"days\":0}"));
        assertEquals("서비스 이용 완료 후 달력일 2일 뒤 지급", PlatformViewService.payoutRule(
            "{\"day_basis\":\"CALENDAR_DAY\",\"payout_days\":2}", null));
    }

    @Test
    void statementSumsMerchantsOfThatDayAndSkipsDaysWithoutPayout() {
        when(dashboard.platform(1015L)).thenReturn(Optional.of(new DashboardRepository.Platform(1015, "PLT-AIR-001", "누리항공")));
        var from = LocalDateTime.of(2026, 12, 1, 1, 0);
        var to = LocalDateTime.of(2026, 12, 1, 2, 0);
        when(calendar.calendar()).thenReturn(new BusinessCalendarService.Calendar(LocalDate.of(2026, 12, 2), null, null, List.of(
            new BusinessCalendarService.Day(LocalDate.of(2026, 12, 1), false, 4, "DONE", from, to),
            new BusinessCalendarService.Day(LocalDate.of(2026, 12, 2), false, 4, "DONE", to, to.plusHours(1)),
            new BusinessCalendarService.Day(LocalDate.of(2026, 12, 3), false, 0, "NEXT", null, null))));
        when(repository.paidByMerchant(1015L, from, to)).thenReturn(List.of(
            line(10043, 2, "1000", "70", "930"), line(10045, 1, "500", "35", "465")));
        when(repository.paidByMerchant(1015L, to, to.plusHours(1))).thenReturn(List.of());

        var result = service.statements(1015L);

        assertEquals(1, result.statements().size());
        var s = result.statements().get(0);
        assertEquals(LocalDate.of(2026, 12, 1), s.date());
        assertEquals(3, s.count());
        assertEquals("1500", s.baseAmount());
        assertEquals("105", s.platformFeeAmount());
        assertEquals("1395", s.sellerAmount());
        assertEquals(2, s.merchants().size());
    }

    private static PlatformViewRepository.PaidLine line(long merchantId, long count, String base, String fee, String seller) {
        var used = LocalDateTime.of(2026, 11, 28, 3, 0);
        return new PlatformViewRepository.PaidLine(merchantId, "입점사" + merchantId, count, new BigDecimal(base),
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(fee), new BigDecimal(seller), new BigDecimal(fee), used, used);
    }
}
