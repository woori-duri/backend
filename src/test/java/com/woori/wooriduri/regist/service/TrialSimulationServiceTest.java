/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험 계산이 승인 규칙대로 수수료를 절사하고, 영업일·달력일 지급일과 주말 순연, 환불·이용 전 처리, 은행 보관 잔액·수수료 입금 횟수, 올린 거래 검사를 하는지 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.regist.dto.TrialSimulationRequest;
import com.woori.wooriduri.regist.repository.TrialRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class TrialSimulationServiceTest {
    private static final TrialRepository.Template AIR = new TrialRepository.Template(1, "AIR", "항공", "AIR-PAYMENT-V1",
        "{\"rate\": 7.0, \"unit\": \"PERCENT\"}", "{\"days\": 0, \"event\": \"FLIGHT_COMPLETED\"}",
        "{\"timezone\": \"Asia/Seoul\", \"day_basis\": \"BUSINESS_DAY\", \"payout_days\": 3, \"payout_time\": \"10:00:00\", \"holiday_dates\": []}");
    private static final TrialRepository.Template PHM = new TrialRepository.Template(3, "PHM", "의약품", "PHM-PAYMENT-V1",
        "{\"rate\": 8.0}", "{\"days\": 0, \"event\": \"DELIVERY_COMPLETED\"}",
        "{\"timezone\": \"Asia/Seoul\", \"day_basis\": \"CALENDAR_DAY\", \"payout_days\": 2, \"payout_time\": \"14:00:00\", \"holiday_dates\": []}");

    private final TrialRepository repository = mock(TrialRepository.class);
    private final TrialSimulationService service = new TrialSimulationService(repository);

    private static TrialSimulationRequest.Trade trade(String id, String paid, String completed, long amount, boolean canceled) {
        return new TrialSimulationRequest.Trade(id, paid, completed, amount, canceled);
    }

    @Test
    void businessDayRuleFloorsFeeAndMarksWeekendDelay() {
        when(repository.approvedTemplate(1L)).thenReturn(Optional.of(AIR));
        var result = service.simulate(new TrialSimulationRequest(1L, "UPLOAD", null, List.of(
            trade("A", "2026-12-01", "2026-12-04 09:00", 1_000_001, false),   // 금 탑승 → 월·화·수 = 12/9
            trade("B", "2026-12-01", null, 500_000, false),                   // 이용 전
            trade("C", "2026-12-02", null, 300_000, true))));                 // 환불

        var s = result.summary();
        assertEquals(3, s.orderCount());
        assertEquals(1_800_001, s.orderAmount());
        assertEquals(1, s.payoutCount());
        assertEquals(70_000, s.platformFee());          // 1,000,001 × 7% = 70,000.07 → 절사
        assertEquals(930_001, s.sellerAmount());
        assertEquals(1, s.refundCount());
        assertEquals(1, s.beforeUsageCount());
        assertEquals(1, s.shiftedCount());              // 달력일로는 12/7(월)이지만 주말을 건너뛰어 12/9
        assertEquals("8.0", s.avgDaysToPayout());       // 12/1 결제 → 12/9 지급
        assertEquals("2026-12-09", result.example().payoutDate());
        assertEquals("10:00", result.example().payoutTime());
        var paidDay = result.days().stream().filter(d -> d.date().equals("2026-12-09")).findFirst().orElseThrow();
        assertEquals(930_001, paidDay.sellerAmount());
        assertTrue(result.days().stream().filter(d -> d.date().equals("2026-12-05")).findFirst().orElseThrow().weekend());
        // 보관 잔액: 12/1 1,500,001 유입 → 12/2 300,000 유입·당일 환불 → 12/9 1,000,001 지급 후 이용 전 500,000만 남음
        assertEquals(1, s.feeDepositCount());
        assertEquals(1_500_001, s.maxHeld());
        assertEquals("2026-12-01", s.maxHeldDate());
        assertEquals(500_000, result.days().getLast().heldAmount());
        assertEquals(1_000_001, paidDay.sellerAmount() + paidDay.platformFee());
        assertEquals(List.of("SHIFTED", "BEFORE_USAGE", "REFUNDED"), result.rows().stream().map(r -> r.status()).toList());
    }

    @Test
    void calendarDayRulePushesWeekendPayoutToMonday() {
        when(repository.approvedTemplate(3L)).thenReturn(Optional.of(PHM));
        var result = service.simulate(new TrialSimulationRequest(3L, "UPLOAD", null, List.of(
            trade("P", "2026-12-01", "2026-12-03 18:00", 100_000, false),   // 목 배송 + 2일 = 토 → 월 12/7
            trade("Q", "2026-12-01", "2026-12-01 18:00", 100_000, false)))); // 화 + 2일 = 목 12/3

        assertEquals(1, result.summary().shiftedCount());
        assertEquals(8_000, result.rows().get(0).platformFee());
        var shifted = result.rows().stream().filter(r -> r.status().equals("SHIFTED")).findFirst().orElseThrow();
        assertEquals("2026-12-07", shifted.payoutDate());
        assertFalse(result.example().shifted());
        assertEquals("2026-12-03", result.example().payoutDate());
    }

    @Test
    void sampleSourceUsesAnonymousIdsAndChosenWeeks() {
        when(repository.approvedTemplate(1L)).thenReturn(Optional.of(AIR));
        when(repository.sampleTrades(org.mockito.ArgumentMatchers.eq("AIR"), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of(
            new TrialRepository.SampleTrade(new BigDecimal("200000"), false,
                LocalDateTime.of(2026, 12, 1, 1, 0), LocalDateTime.of(2026, 12, 2, 1, 0))));

        var result = service.simulate(new TrialSimulationRequest(1L, "SAMPLE", 1, null));
        assertEquals("2026-12-01", result.period().start());
        assertEquals("2026-12-07", result.period().end());
        assertEquals("A-1001", result.rows().get(0).orderId());
        assertThrows(ResponseStatusException.class, () -> service.simulate(new TrialSimulationRequest(1L, "SAMPLE", 5, null)));
    }

    @Test
    void rejectsUnapprovedRuleAndBadUploadRows() {
        when(repository.approvedTemplate(1L)).thenReturn(Optional.of(AIR));
        when(repository.approvedTemplate(99L)).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.simulate(new TrialSimulationRequest(99L, "SAMPLE", 1, null)));
        assertThrows(ResponseStatusException.class, () -> service.simulate(new TrialSimulationRequest(1L, "UPLOAD", null, List.of())));
        assertThrows(ResponseStatusException.class, () -> service.simulate(new TrialSimulationRequest(1L, "UPLOAD", null,
            List.of(trade("A", "2026/12/01", null, 1000, false)))));
        assertThrows(ResponseStatusException.class, () -> service.simulate(new TrialSimulationRequest(1L, "UPLOAD", null,
            List.of(trade("A", "2026-12-05", "2026-12-01", 1000, false)))));
        assertThrows(ResponseStatusException.class, () -> service.simulate(new TrialSimulationRequest(1L, "UPLOAD", null,
            List.of(trade("A", "2026-12-01", null, 0, false)))));
    }
}
