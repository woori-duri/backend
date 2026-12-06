/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자 정산 예정·내역·명세서·지급 계좌가 소속 없는 요청을 막고, 상태별 건수·금액(계산 전은 주문 금액)과 페이지, 자기 입점사만 담은 명세를 바르게 만드는지 검증합니다.
 */
package com.woori.wooriduri.analytics.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.analytics.dto.MerchantSettlementListResponse.Row;
import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.analytics.repository.PlatformViewRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class MerchantViewServiceTest {
    private final DashboardRepository dashboard = mock(DashboardRepository.class);
    private final PlatformViewRepository repository = mock(PlatformViewRepository.class);
    private final ParticipantDashboardService participant = mock(ParticipantDashboardService.class);
    private final BusinessCalendarService calendar = mock(BusinessCalendarService.class);
    private final MerchantViewService service = new MerchantViewService(dashboard, repository, participant, calendar);

    private void merchant() {
        when(dashboard.merchant(10045L)).thenReturn(Optional.of(
            new DashboardRepository.Merchant(10045, 1015, "MCT-AIR-005-003", "누리항공 3사업부", "ACTIVE")));
        when(dashboard.platform(1015L)).thenReturn(Optional.of(new DashboardRepository.Platform(1015, "PLT-AIR-005", "누리항공")));
    }

    @Test
    void requestWithoutMerchantIsForbiddenAndReadsNothing() {
        assertThrows(ResponseStatusException.class, () -> service.settlements(null, "ALL", 0, 20));
        assertThrows(ResponseStatusException.class, () -> service.statements(null));
        assertThrows(ResponseStatusException.class, () -> service.account(null));
        assertThrows(ResponseStatusException.class, () -> service.items(null, LocalDate.of(2026, 12, 1), 0, 20));
        verify(participant, never()).merchantSettlements(anyLong(), anyLong());
        verify(repository, never()).merchants(anyLong());
    }

    @Test
    void settlementsCountStatusesUsingOrderAmountBeforeCalculation() {
        merchant();
        when(participant.merchantSettlements(1015L, 10045L)).thenReturn(List.of(
            row(1, "PAID", "1000", "930"), row(2, "PAID", "500", "465"), row(3, "WAITING_USAGE", "800", null)));

        var all = service.settlements(10045L, "ALL", 0, 20);
        assertEquals("누리항공 3사업부", all.merchantName());
        assertEquals(3, all.total());
        assertEquals("2195", all.counts().get(0).amount());
        var waiting = all.counts().stream().filter(c -> c.status().equals("WAITING_USAGE")).findFirst().orElseThrow();
        assertEquals("800", waiting.amount());

        var secondPaid = service.settlements(10045L, "PAID", 1, 1);
        assertEquals(2, secondPaid.total());
        assertEquals(2, secondPaid.items().get(0).itemId());
        var searched = service.settlements(10045L, "ALL", "ord-2", 0, 20);
        assertEquals(1, searched.total());
        assertEquals(2, searched.items().get(0).itemId());
        assertThrows(ResponseStatusException.class, () -> service.settlements(10045L, "DROP", 0, 20));
        assertThrows(ResponseStatusException.class, () -> service.settlements(10045L, "ALL", 0, 51));
    }

    @Test
    void statementKeepsOnlyOwnMerchantAndSkipsDaysWithoutOwnPayout() {
        merchant();
        var from = LocalDateTime.of(2026, 12, 1, 1, 0);
        var to = LocalDateTime.of(2026, 12, 1, 2, 0);
        when(calendar.calendar()).thenReturn(new BusinessCalendarService.Calendar(LocalDate.of(2026, 12, 2), null, null, List.of(
            new BusinessCalendarService.Day(LocalDate.of(2026, 12, 1), false, 4, "DONE", from, to),
            new BusinessCalendarService.Day(LocalDate.of(2026, 12, 2), false, 4, "DONE", to, to.plusHours(1)))));
        when(repository.paidByMerchant(1015L, from, to)).thenReturn(List.of(
            line(10043, "1000", "930"), line(10045, "500", "465")));
        when(repository.paidByMerchant(1015L, to, to.plusHours(1))).thenReturn(List.of(line(10043, "700", "651")));

        var result = service.statements(10045L);

        assertEquals(1, result.statements().size());
        assertEquals(LocalDate.of(2026, 12, 1), result.statements().get(0).date());
        assertEquals("465", result.statements().get(0).sellerAmount());
    }

    private static Row row(long id, String status, String order, String seller) {
        var date = LocalDate.of(2026, 12, 1);
        return new Row(id, "ORD-" + id, date, date, order, seller == null ? null : order, seller == null ? null : "0",
            seller == null ? null : "0", seller == null ? null : String.valueOf(Long.parseLong(order) - Long.parseLong(seller)),
            seller, date, "PAID".equals(status) ? date : null, status, null);
    }

    private static PlatformViewRepository.PaidLine line(long merchantId, String base, String seller) {
        var used = LocalDateTime.of(2026, 11, 28, 3, 0);
        var fee = new BigDecimal(base).subtract(new BigDecimal(seller));
        return new PlatformViewRepository.PaidLine(merchantId, "입점사" + merchantId, 1, new BigDecimal(base),
            BigDecimal.ZERO, BigDecimal.ZERO, fee, new BigDecimal(seller), fee, used, used);
    }
}
