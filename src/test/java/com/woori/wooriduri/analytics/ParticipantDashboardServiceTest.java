/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼·입점사 대시보드가 세션 소속만 조회하고 지급 완료·지급일 대기·이용 전·보류를 올바르게 나누며 주문별 플랫폼 수수료를 바르게 붙이는지 검증합니다.
 */
package com.woori.wooriduri.analytics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse;
import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.analytics.repository.DashboardRepository.Item;
import com.woori.wooriduri.analytics.service.BusinessCalendarService;
import com.woori.wooriduri.analytics.service.ParticipantDashboardService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ParticipantDashboardServiceTest {
    private final BusinessCalendarService calendar = mock(BusinessCalendarService.class);
    private final DashboardRepository repository = mock(DashboardRepository.class);
    private final ParticipantDashboardService service = new ParticipantDashboardService(calendar, repository);

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D4 = LocalDate.of(2026, 12, 4);

    private void setUp() {
        var day1 = new BusinessCalendarService.Day(D1, false, 4, "DONE",
            LocalDateTime.of(2026, 12, 5, 8, 0), LocalDateTime.of(2026, 12, 5, 8, 10));
        var day4 = new BusinessCalendarService.Day(D4, false, 0, "NEXT", null, null);
        when(calendar.calendar()).thenReturn(new BusinessCalendarService.Calendar(D1, D4, "PG_CLOSE", List.of(day1, day4)));
        when(calendar.now()).thenReturn("2026-12-05T09:00:00Z");
        when(repository.platform(1015L)).thenReturn(Optional.of(new DashboardRepository.Platform(1015, "PLT-AIR-005", "누리항공")));
        when(repository.merchant(10045L)).thenReturn(Optional.of(
            new DashboardRepository.Merchant(10045, 1015, "MCT-AIR-005-003", "누리항공 3사업부", "ACTIVE")));
        when(repository.orders(anyString(), any(), any(), any(), any())).thenReturn(new long[] {0, 0});
        when(repository.pgPayments(anyString(), any(), any())).thenReturn(DashboardRepository.Amount.ZERO);
        when(repository.refunds(anyString(), any())).thenReturn(DashboardRepository.Amount.ZERO);
        when(repository.items(eq(1015L), eq(10045L))).thenReturn(List.of(
            item(1, "ELIGIBLE", null, "APPROVED", D1, "EXCLUDED", "VALID", LocalDateTime.of(2026, 12, 5, 8, 5)),
            item(2, "ELIGIBLE", null, "APPROVED", D4, "WAITING", "VALID", null),
            item(3, "WAITING_USAGE", null, "PENDING", null, null, null, null),
            item(4, "ELIGIBLE", null, "APPROVED", D4, "HELD", "INVALID", null)));
    }

    private static Item item(long id, String eligibility, String reason, String approval, LocalDate payout,
                             String payoutStatus, String sellerCheck, LocalDateTime paidAt) {
        return new Item(id, 10045, "누리항공 3사업부", eligibility, reason, approval, payout,
            approval.equals("APPROVED") ? BigDecimal.valueOf(1000 * id) : null, BigDecimal.valueOf(5000),
            "ORD-" + id, LocalDateTime.of(2026, 11, 30, 3, 0), null, payoutStatus, sellerCheck, paidAt,
            paidAt == null ? null : BigDecimal.valueOf(1000 * id),
            approval.equals("APPROVED") ? BigDecimal.valueOf(70 * id) : null,
            paidAt == null ? null : BigDecimal.valueOf(70 * id),
            approval.equals("APPROVED") ? BigDecimal.valueOf(1070 * id) : null, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @Test void merchantSeesOnlyOwnItemsAndStatusesAreSplit() {
        setUp();
        var result = service.merchant(10045L);
        verify(repository).items(1015L, 10045L);
        var s = result.summary();
        assertEquals(1, s.paidCount());
        assertEquals(1, s.dueCount());
        assertEquals(D4, s.nextDate());
        assertEquals("2000", s.nextAmount());
        assertEquals(1, s.waitingUsage());
        assertEquals(1, s.held());
        assertEquals(1, result.days().getFirst().paidCount());
        assertEquals(1, result.days().get(1).dueCount());
        var held = result.issues().getFirst();
        assertEquals("HELD", held.status());
        assertEquals("입점사 정산 계좌 확인 필요", held.reason());
        assertTrue(result.orders().stream().anyMatch(o -> o.status().equals("WAITING_USAGE") && o.amountIsOrder()));
        // 플랫폼 수수료: 지급 완료는 실제 송금액, 승인 건은 계산액, 계산 전(이용 전)은 없음
        var fee = result.orders().stream().collect(java.util.stream.Collectors.toMap(
            ParticipantDashboardResponse.OrderRow::itemId, o -> String.valueOf(o.platformFee())));
        assertEquals("70", fee.get(1L));
        assertEquals("140", fee.get(2L));
        assertEquals("null", fee.get(3L));
    }

    @Test void accountWithoutAffiliationIsRejected() {
        assertThrows(ResponseStatusException.class, () -> service.platform(null));
        assertThrows(ResponseStatusException.class, () -> service.merchant(null));
        verifyNoInteractions(repository);
    }
}
