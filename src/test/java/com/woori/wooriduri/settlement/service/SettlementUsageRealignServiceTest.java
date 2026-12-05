/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 이용 전 승인 항목은 이용 대기로 되돌리고, 이용 완료 항목은 이용 완료 시각 + 계약 일수 기준 지급일로 다시 저장하는지 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.woori.wooriduri.settlement.repository.SettlementUsageRealignRepository;
import com.woori.wooriduri.settlement.repository.SettlementUsageRealignRepository.Reschedule;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class SettlementUsageRealignServiceTest {
    private static final String CYCLE = """
        {"payout_days":3,"day_basis":"BUSINESS_DAY","payout_time":"10:00:00","timezone":"Asia/Seoul","holiday_dates":[]}""";
    private final LocalDateTime now = LocalDateTime.of(2026, 12, 5, 4, 0);

    @SuppressWarnings("unchecked")
    private SettlementUsageRealignService service(SettlementUsageRealignRepository repository) {
        var transaction = mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call ->
            ((TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null));
        return new SettlementUsageRealignService(repository, transaction, Clock.fixed(now.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
    }

    @Test void revertsUnusedAndReschedulesCompletedFromUsageTime() {
        var repository = mock(SettlementUsageRealignRepository.class);
        when(repository.findUnusedApproved()).thenReturn(List.of(302L, 311L));
        when(repository.revertToUsageWait(List.of(302L, 311L), now)).thenReturn(2);
        // 이용 완료: 2026-12-03(목) 한국 10:00 → 3영업일 뒤 12-08(화) 10:00 한국 = 01:00 UTC
        var completed = new Reschedule(500L, LocalDateTime.of(2026, 12, 3, 1, 0), CYCLE);
        when(repository.findMisalignedCompleted()).thenReturn(List.of(completed));
        when(repository.saveReschedule(any(), any(), any(), any())).thenReturn(1);

        var result = service(repository).realign();

        assertEquals(new SettlementUsageRealignService.Result(2, 1), result);
        verify(repository).saveReschedule(completed, LocalDate.of(2026, 12, 8), LocalDateTime.of(2026, 12, 8, 1, 0), now);
    }

    @Test void nothingToFixChangesNothing() {
        var repository = mock(SettlementUsageRealignRepository.class);
        when(repository.findUnusedApproved()).thenReturn(List.of());
        when(repository.findMisalignedCompleted()).thenReturn(List.of());

        assertEquals(new SettlementUsageRealignService.Result(0, 0), service(repository).realign());
        verify(repository, never()).saveReschedule(any(), any(), any(), any());
    }

    @Test void brokenCycleIsSkippedNotFatal() {
        var repository = mock(SettlementUsageRealignRepository.class);
        when(repository.findUnusedApproved()).thenReturn(List.of());
        when(repository.findMisalignedCompleted()).thenReturn(List.of(new Reschedule(9L, now, "{}")));

        assertEquals(new SettlementUsageRealignService.Result(0, 0), service(repository).realign());
        verify(repository, never()).saveReschedule(any(), any(), any(), any());
    }
}
