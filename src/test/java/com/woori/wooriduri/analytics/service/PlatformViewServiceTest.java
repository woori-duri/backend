/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 거래·정산·입점사 관리·정산 명세가 소속 없는 요청을 막고, 계약 수수료율·지급 규칙 문장, 업무일별 명세 합계, 상태별 거래 건수·금액과 페이지를 바르게 만드는지 검증합니다.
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

import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse.OrderRow;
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
        assertThrows(ResponseStatusException.class, () -> service.transactions(null, "ALL", 0, 20));
        verify(participant, never()).platformOrders(anyLong());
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

    @Test
    void transactionsCountEveryStatusAndPageTheChosenOne() {
        when(dashboard.platform(1015L)).thenReturn(Optional.of(new DashboardRepository.Platform(1015, "PLT-AIR-001", "누리항공")));
        when(participant.platformOrders(1015L)).thenReturn(List.of(
            order(1, "PAID", "1000"), order(2, "PAID", "500"), order(3, "DUE", "300"), order(4, "HELD", "200")));

        var all = service.transactions(1015L, "ALL", 0, 20);
        assertEquals(4, all.total());
        assertEquals("ALL", all.counts().get(0).status());
        assertEquals("2000", all.counts().get(0).amount());
        var paid = all.counts().stream().filter(c -> c.status().equals("PAID")).findFirst().orElseThrow();
        assertEquals(2, paid.count());
        assertEquals("1500", paid.amount());
        assertEquals("150", paid.platformFee());
        assertEquals("180", all.counts().get(0).platformFee());
        assertEquals(0, all.counts().stream().filter(c -> c.status().equals("WAITING_USAGE")).findFirst()
            .orElseThrow().count());

        var secondPaid = service.transactions(1015L, "PAID", 1, 1);
        assertEquals(2, secondPaid.total());
        assertEquals(1, secondPaid.items().size());
        assertEquals(2, secondPaid.items().get(0).itemId());

        var searched = service.transactions(1015L, "ALL", "ORD-3", 0, 20);
        assertEquals(1, searched.total());
        assertEquals("DUE", searched.items().get(0).status());
        assertThrows(ResponseStatusException.class, () -> service.transactions(1015L, "DROP", 0, 20));
        assertThrows(ResponseStatusException.class, () -> service.transactions(1015L, "ALL", 0, 51));
        assertThrows(ResponseStatusException.class, () -> service.transactions(1015L, "ALL", -1, 20));
    }

    private static OrderRow order(long itemId, String status, String amount) {
        var date = LocalDate.of(2026, 12, 1);
        return new OrderRow(itemId, "ORD-" + itemId, "입점사", date, date, amount, false, date,
            "PAID".equals(status) ? date : null, status, "HELD".equals(status) ? "은행 확인 중" : null,
            "HELD".equals(status) ? null : String.valueOf(Long.parseLong(amount) / 10));
    }

    private static PlatformViewRepository.PaidLine line(long merchantId, long count, String base, String fee, String seller) {
        var used = LocalDateTime.of(2026, 11, 28, 3, 0);
        return new PlatformViewRepository.PaidLine(merchantId, "입점사" + merchantId, count, new BigDecimal(base),
            BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(fee), new BigDecimal(seller), new BigDecimal(fee), used, used);
    }
}
