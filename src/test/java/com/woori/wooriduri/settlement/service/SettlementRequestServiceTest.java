/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 일일 정산 요청의 중복 방지와 빈 요청 롤백을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.settlement.repository.SettlementRequestRepository;
import com.woori.wooriduri.settlement.repository.SettlementRequestRepository.ExistingRequest;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class SettlementRequestServiceTest {
    private final SettlementRequestRepository repository = mock(SettlementRequestRepository.class);
    private final TransactionTemplate transaction = mock(TransactionTemplate.class);
    private final TransactionStatus status = mock(TransactionStatus.class);
    private final SettlementRequestService service = new SettlementRequestService(repository, transaction);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void executeTransactionCallback() {
        when(transaction.execute(any())).thenAnswer(invocation ->
            ((TransactionCallback<SettlementRequestService.Result>) invocation.getArgument(0))
                .doInTransaction(status));
    }

    /** 신규 회차와 심사 대기 항목을 같은 처리에서 생성합니다. */
    @Test
    void createsRequestWithPendingItems() {
        when(repository.findCandidatePlatformIds()).thenReturn(List.of(7L));
        when(repository.lockPlatform(7L)).thenReturn(true);
        when(repository.insertRequest(7L, "AUTO-20261202")).thenReturn(11L);
        when(repository.insertPendingItems(7L, 11L)).thenReturn(3);

        assertEquals(new SettlementRequestService.Result(1, 3),
            service.createDailyRequests(LocalDate.of(2026, 12, 2)));
        verify(repository).insertPendingItems(7L, 11L);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 이미 진행 중인 회차에는 새 요청 대신 새 주문 항목만 추가합니다.
     */
    @Test
    void reusesProcessingRequest() {
        when(repository.findCandidatePlatformIds()).thenReturn(List.of(7L));
        when(repository.lockPlatform(7L)).thenReturn(true);
        when(repository.findRequest(7L, "AUTO-20261202"))
            // 이전 명세: new ExistingRequest(11L, null, "PROCESSING")
            .thenReturn(new ExistingRequest(11L, "PROCESSING"));
        when(repository.insertPendingItems(7L, 11L)).thenReturn(2);

        assertEquals(new SettlementRequestService.Result(0, 2),
            service.createDailyRequests(LocalDate.of(2026, 12, 2)));
        verify(repository).insertPendingItems(7L, 11L);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 후보가 갱신 중 사라지면 빈 정산 요청을 롤백합니다.
     */
    @Test
    void rollsBackEmptyRequest() {
        when(repository.findCandidatePlatformIds()).thenReturn(List.of(7L));
        when(repository.lockPlatform(7L)).thenReturn(true);
        when(repository.insertRequest(eq(7L), eq("AUTO-20261202"))).thenReturn(11L);
        when(repository.insertPendingItems(7L, 11L)).thenReturn(0);

        assertEquals(new SettlementRequestService.Result(0, 0),
            service.createDailyRequests(LocalDate.of(2026, 12, 2)));
        verify(status).setRollbackOnly();
    }

    /** 완료된 회차에는 뒤늦은 주문을 덧붙이지 않습니다. */
    @Test
    void leavesCompletedRequestClosed() {
        when(repository.findCandidatePlatformIds()).thenReturn(List.of(7L));
        when(repository.lockPlatform(7L)).thenReturn(true);
        when(repository.findRequest(7L, "AUTO-20261202"))
            // 이전 명세: new ExistingRequest(11L, null, "COMPLETED")
            .thenReturn(new ExistingRequest(11L, "COMPLETED"));

        assertEquals(new SettlementRequestService.Result(0, 0),
            service.createDailyRequests(LocalDate.of(2026, 12, 2)));
    }
}
