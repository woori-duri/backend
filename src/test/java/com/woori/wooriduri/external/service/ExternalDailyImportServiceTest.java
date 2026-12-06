/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 마감 수집이 기준 시각을 UTC로 넘기고, 수집 위치를 성공 시에만 옮기며, 단계별 결과·실패 격리·실행 순서를 지키는지 검증합니다.
 */
package com.woori.wooriduri.external.service;

import java.time.LocalDateTime;
import java.util.List;

import com.woori.wooriduri.external.dto.CollectStepResponse;
import com.woori.wooriduri.external.service.ExternalTradeCheckpointService.Stream;
import com.woori.wooriduri.external.service.ExternalTradeImportService.NewCollection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalDailyImportServiceTest {
    private static final LocalDateTime AS_OF_KST = LocalDateTime.of(2026, 12, 5, 5, 10);
    private static final LocalDateTime AS_OF_UTC = LocalDateTime.of(2026, 12, 4, 20, 10);

    private final ExternalTradeImportService trades = mock(ExternalTradeImportService.class);
    private final ExternalTradeCheckpointService checkpoints = mock(ExternalTradeCheckpointService.class);
    private final PgBatchImportService batches = mock(PgBatchImportService.class);
    private final PgRemittanceImportService remittances = mock(PgRemittanceImportService.class);
    private final PgBatchReadinessService readiness = mock(PgBatchReadinessService.class);
    private final ExternalRefundImportService refunds = mock(ExternalRefundImportService.class);
    private final ExternalRefundReplyService replies = mock(ExternalRefundReplyService.class);
    private final ExternalRefundDeliveryService delivery = mock(ExternalRefundDeliveryService.class);
    private final MockPgCustomerRefundService mockPgRefund = mock(MockPgCustomerRefundService.class);

    private ExternalDailyImportService service(boolean mockPgRefundEnabled) {
        return new ExternalDailyImportService(trades, checkpoints, batches, remittances, readiness,
            refunds, replies, delivery, mockPgRefund, mockPgRefundEnabled);
    }

    @BeforeEach
    void setUp() {
        when(checkpoints.loadOrInitialize(eq(Stream.PLATFORM_ORDER), any())).thenReturn(100L);
        when(checkpoints.loadOrInitialize(eq(Stream.PG_PAYMENT), any())).thenReturn(200L);
        when(trades.collectNewOrders(eq(100L), any())).thenReturn(new NewCollection(100L, 0));
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(new NewCollection(200L, 0));
        when(batches.collect()).thenReturn(new PgBatchImportService.ImportResult(0, 0, 0));
        when(remittances.collect()).thenReturn(new PgRemittanceImportService.ImportResult(0, 0));
        when(delivery.deliver()).thenReturn(new ExternalRefundDeliveryService.DeliveryResult(0, 0));
        when(readiness.findReadyBatches()).thenReturn(List.of());
    }

    @Test
    void passesKoreanAsOfAsUtcAndReportsCountsPerStep() {
        when(trades.collectNewOrders(100L, AS_OF_UTC)).thenReturn(new NewCollection(106L, 6));
        when(trades.collectNewPayments(200L, AS_OF_UTC)).thenReturn(new NewCollection(206L, 6));
        when(batches.collect()).thenReturn(new PgBatchImportService.ImportResult(3, 0, 0));
        when(remittances.collect()).thenReturn(new PgRemittanceImportService.ImportResult(3, 0));

        var response = service(false).collect(AS_OF_KST);

        // KST 05:10은 UTC 전날 20:10이다. 이 시각보다 미래인 원천은 수집하지 않는다.
        verify(trades).collectNewOrders(100L, AS_OF_UTC);
        verify(checkpoints).advance(Stream.PLATFORM_ORDER, 106L);
        verify(checkpoints).advance(Stream.PG_PAYMENT, 206L);
        assertEquals(AS_OF_KST, response.asOf());
        assertEquals(10, response.steps().size());
        assertEquals(CollectStepResponse.ok("ORDER_NEW", 6L, "수집 위치 100 → 106"), response.steps().get(0));
        assertEquals(3L, step(response.steps(), "PG_STATEMENT").count());
        assertEquals(3L, step(response.steps(), "PG_REMITTANCE").count());
        assertEquals(0, response.readyBatches());
    }

    @Test
    void doesNotMoveCheckpointWhenNothingNew() {
        service(false).collect(AS_OF_KST);

        verify(checkpoints, never()).advance(any(), anyLong());
    }

    @Test
    void initialPositionComesFromAlreadyCollectedBankData() {
        when(trades.collectedOrderId()).thenReturn(0L);
        when(trades.collectedPaymentId()).thenReturn(0L);
        var orderStart = org.mockito.ArgumentCaptor.forClass(java.util.function.LongSupplier.class);
        var paymentStart = org.mockito.ArgumentCaptor.forClass(java.util.function.LongSupplier.class);

        service(false).collect(AS_OF_KST);

        verify(checkpoints).loadOrInitialize(eq(Stream.PLATFORM_ORDER), orderStart.capture());
        verify(checkpoints).loadOrInitialize(eq(Stream.PG_PAYMENT), paymentStart.capture());
        // 은행이 초기화되어 수집분이 없으면 원천 끝이 아니라 0부터 다시 수집한다.
        assertEquals(0L, orderStart.getValue().getAsLong());
        assertEquals(0L, paymentStart.getValue().getAsLong());
        verify(trades, never()).latestOrderId();
        verify(trades, never()).latestPaymentId();
    }

    @Test
    void runsStepsInOrder() {
        service(false).collect(AS_OF_KST);

        var order = inOrder(trades, batches, remittances, refunds, replies, delivery);
        order.verify(trades).collectNewOrders(eq(100L), any());
        order.verify(trades).collectNewPayments(eq(200L), any());
        // 기존 행 변경(체크아웃 완료·결제 취소)은 신규 수집 뒤, 명세·송금보다 먼저 반영한다.
        order.verify(trades).recheckOpenOrders();
        order.verify(trades).recheckOpenPayments();
        order.verify(batches).collect();
        order.verify(remittances).collect();
        order.verify(refunds).collectRequests(any());
        order.verify(refunds).collectResults();
        order.verify(replies).enqueue();
        order.verify(delivery).deliver();
        verify(mockPgRefund, never()).generateResults();
    }

    @Test
    void failedStepIsReportedAndLaterStepsStillRun() {
        when(trades.collectNewOrders(eq(100L), any())).thenThrow(new IllegalStateException("원천 조회 실패"));
        when(trades.recheckOpenOrders()).thenThrow(new IllegalStateException("원천 조회 실패"));
        doThrow(new IllegalStateException("원천 조회 실패")).when(refunds).collectRequests(any());

        var response = service(true).collect(AS_OF_KST);

        verify(checkpoints, never()).advance(eq(Stream.PLATFORM_ORDER), anyLong());
        assertEquals("FAILED", step(response.steps(), "ORDER_NEW").status());
        assertEquals("FAILED", step(response.steps(), "ORDER_RECHECK").status());
        assertEquals("FAILED", step(response.steps(), "REFUND_REQUEST").status());
        // 실패 응답에는 내부 예외 메시지를 싣지 않는다.
        assertEquals(CollectStepResponse.failed("ORDER_NEW").detail(), step(response.steps(), "ORDER_NEW").detail());
        verify(batches).collect();
        verify(remittances).collect();
        verify(refunds, times(2)).collectResults();
        verify(mockPgRefund).generateResults();
        assertEquals("OK", step(response.steps(), "MOCK_PG_REFUND").status());
    }

    @Test
    void readinessFailureLeavesCountEmpty() {
        when(readiness.findReadyBatches()).thenThrow(new IllegalStateException("조회 실패"));

        assertNull(service(false).collect(AS_OF_KST).readyBatches());
    }

    @Test
    void rejectsConcurrentRunWhileCollecting() throws Exception {
        var service = service(false);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(trades.recheckOpenOrders()).thenAnswer(invocation -> {
            entered.countDown();
            release.await();
            return 0;
        });
        var first = new Thread(() -> service.collect(AS_OF_KST));
        first.start();
        entered.await();

        // 버튼 연타나 스케줄과 버튼이 겹치면 두 번째 실행은 거절된다.
        assertThrows(ExternalJobBusyException.class, () -> service.collect(AS_OF_KST));
        release.countDown();
        first.join();
    }

    private static CollectStepResponse step(List<CollectStepResponse> steps, String name) {
        return steps.stream().filter(s -> s.step().equals(name)).findFirst().orElseThrow();
    }
}
