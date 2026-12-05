/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 자동 정산의 실행 순서와 실패 복구 및 동시 실행 차단을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class SettlementPipelineServiceTest {
    private final TradeReconciliationService trades = mock(TradeReconciliationService.class);
    private final SettlementRequestService requests = mock(SettlementRequestService.class);
    private final SettlementEligibilityService eligibility = mock(SettlementEligibilityService.class);
    private final SettlementCalculationService calculation = mock(SettlementCalculationService.class);
    private final SettlementScheduleService schedule = mock(SettlementScheduleService.class);
    private final SettlementApprovalService approval = mock(SettlementApprovalService.class);
    private final PgFundingReconciliationService funding = mock(PgFundingReconciliationService.class);
    private final SettlementPayoutCheckService checks = mock(SettlementPayoutCheckService.class);
    private final SettlementPayoutDispatchService dispatch = mock(SettlementPayoutDispatchService.class);
    private final SettlementPipelineService pipeline = new SettlementPipelineService(trades, requests,
        eligibility, calculation, schedule, approval, funding, checks, dispatch);

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 처리 건수가 없는 주기에도 지급 예정일 도래 건까지 검사하고 다음 주기에 다시 실행합니다.
     */
    @Test void processesEveryStageInOrderOnEveryCycle() {
        for (int cycle = 0; cycle < 2; cycle++) {
            assertTrue(pipeline.processPending());
            var order = inOrder(trades, requests, eligibility, calculation, schedule, approval, funding, checks, dispatch);
            order.verify(trades).reconcile();
            order.verify(requests).createDailyRequests();
            order.verify(eligibility).evaluatePending();
            order.verify(calculation).calculatePending();
            order.verify(schedule).schedulePending();
            order.verify(approval).approvePending();
            order.verify(funding).reconcilePending();
            order.verify(checks).checkPending();
            order.verify(dispatch).dispatchPayable();
            order.verifyNoMoreInteractions();
            clearInvocations(trades, requests, eligibility, calculation, schedule, approval, funding, checks, dispatch);
        }
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 재원 대사 실패 시 지급을 차단하고 잠금을 해제하여 다음 실행에서 복구합니다.
     */
    @Test void stopsBeforePayoutOnFailureAndAllowsNextCycle() {
        when(funding.reconcilePending()).thenThrow(new IllegalStateException("test failure")).thenReturn(null);
        assertThrows(IllegalStateException.class, pipeline::processPending);
        verifyNoInteractions(checks, dispatch);
        assertTrue(pipeline.processPending());
        verify(checks).checkPending();
        verify(dispatch).dispatchPayable();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 기동 처리와 예약 처리가 겹치면 한 실행만 서비스를 호출합니다.
     */
    @Test void skipsConcurrentCycle() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(trades.reconcile()).thenAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return null;
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(pipeline::processPending);
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertFalse(pipeline.processPending());
            } finally {
                release.countDown();
            }
            assertTrue(first.get(5, TimeUnit.SECONDS));
        }
        verify(trades).reconcile();
        verify(dispatch).dispatchPayable();
    }
}
