/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 마감 수집이 수집 위치를 성공 시에만 옮기고, 미완료 재확인·명세·송금·환불 단계를 순서대로 실행하며 단계별 실패를 격리하는지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.util.List;

import com.woori.wooriduri.external.service.ExternalRefundDeliveryService;
import com.woori.wooriduri.external.service.ExternalRefundImportService;
import com.woori.wooriduri.external.service.ExternalRefundReplyService;
import com.woori.wooriduri.external.service.ExternalTradeCheckpointService;
import com.woori.wooriduri.external.service.MockPgCustomerRefundService;
import com.woori.wooriduri.external.service.ExternalTradeCheckpointService.Stream;
import com.woori.wooriduri.external.service.ExternalTradeImportService;
import com.woori.wooriduri.external.service.PgBatchImportService;
import com.woori.wooriduri.external.service.PgBatchReadinessService;
import com.woori.wooriduri.external.service.PgRemittanceImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalImportSchedulerTest {
    private final ExternalTradeImportService trades = mock(ExternalTradeImportService.class);
    private final ExternalTradeCheckpointService checkpoints = mock(ExternalTradeCheckpointService.class);
    private final PgBatchImportService batches = mock(PgBatchImportService.class);
    private final PgRemittanceImportService remittances = mock(PgRemittanceImportService.class);
    private final PgBatchReadinessService readiness = mock(PgBatchReadinessService.class);
    private final ExternalRefundImportService refunds = mock(ExternalRefundImportService.class);
    private final ExternalRefundReplyService replies = mock(ExternalRefundReplyService.class);
    private final ExternalRefundDeliveryService delivery = mock(ExternalRefundDeliveryService.class);
    private final MockPgCustomerRefundService mockPgRefund = mock(MockPgCustomerRefundService.class);
    private final ExternalImportScheduler scheduler = scheduler(false);

    private ExternalImportScheduler scheduler(boolean mockPgRefundEnabled) {
        return new ExternalImportScheduler(trades, checkpoints, batches, remittances, readiness,
            refunds, replies, delivery, mockPgRefund, mockPgRefundEnabled);
    }

    @BeforeEach
    void setUp() {
        when(delivery.deliver()).thenReturn(new ExternalRefundDeliveryService.DeliveryResult(0, 0));
        when(checkpoints.loadOrInitialize(eq(Stream.PLATFORM_ORDER), any())).thenReturn(100L);
        when(checkpoints.loadOrInitialize(eq(Stream.PG_PAYMENT), any())).thenReturn(200L);
        when(batches.collect()).thenReturn(new PgBatchImportService.ImportResult(0, 0, 0));
        when(remittances.collect()).thenReturn(new PgRemittanceImportService.ImportResult(0, 0));
        when(readiness.findReadyBatches()).thenReturn(List.of());
    }

    @Test
    void advancesCheckpointOnlyWhenNewSourceRowsWereCollected() {
        when(trades.collectNewOrders(eq(100L), any())).thenReturn(105L);
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(200L);

        scheduler.collect();

        verify(checkpoints).advance(Stream.PLATFORM_ORDER, 105L);
        verify(checkpoints, never()).advance(eq(Stream.PG_PAYMENT), anyLong());
    }

    @Test
    void initialPositionComesFromAlreadyCollectedBankDataNotSourceEnd() {
        when(trades.collectNewOrders(eq(100L), any())).thenReturn(100L);
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(200L);
        when(trades.collectedOrderId()).thenReturn(0L);
        when(trades.collectedPaymentId()).thenReturn(0L);
        var orderStart = org.mockito.ArgumentCaptor.forClass(java.util.function.LongSupplier.class);
        var paymentStart = org.mockito.ArgumentCaptor.forClass(java.util.function.LongSupplier.class);

        scheduler.collect();

        verify(checkpoints).loadOrInitialize(eq(Stream.PLATFORM_ORDER), orderStart.capture());
        verify(checkpoints).loadOrInitialize(eq(Stream.PG_PAYMENT), paymentStart.capture());
        // 은행이 초기화되어 수집분이 없으면 원천 끝이 아니라 0부터 다시 수집한다.
        org.junit.jupiter.api.Assertions.assertEquals(0L, orderStart.getValue().getAsLong());
        org.junit.jupiter.api.Assertions.assertEquals(0L, paymentStart.getValue().getAsLong());
        verify(trades).collectedOrderId();
        verify(trades).collectedPaymentId();
        verify(trades, never()).latestOrderId();
        verify(trades, never()).latestPaymentId();
    }

    @Test
    void failedStepDoesNotMoveCheckpointOrStopLaterSteps() {
        when(trades.collectNewOrders(eq(100L), any())).thenThrow(new IllegalStateException("원천 조회 실패"));
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(210L);

        scheduler.collect();

        verify(checkpoints, never()).advance(eq(Stream.PLATFORM_ORDER), anyLong());
        verify(checkpoints).advance(Stream.PG_PAYMENT, 210L);
        verify(batches).collect();
        verify(remittances).collect();
        verify(readiness).findReadyBatches();
    }

    @Test
    void runsRefundStepsAfterTradeAndRemittanceInOrder() {
        when(trades.collectNewOrders(eq(100L), any())).thenReturn(100L);
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(200L);

        scheduler.collect();

        var order = org.mockito.Mockito.inOrder(trades, batches, remittances, refunds, replies, delivery);
        order.verify(trades).collectNewOrders(eq(100L), any());
        order.verify(trades).collectNewPayments(eq(200L), any());
        // 기존 행 변경(체크아웃 완료·결제 취소)은 신규 수집 뒤, 명세·송금보다 먼저 반영한다.
        order.verify(trades).recheckOpenOrders();
        order.verify(trades).recheckOpenPayments();
        order.verify(batches).collect();
        order.verify(remittances).collect();
        order.verify(refunds).collectRequests();
        order.verify(refunds).collectResults();
        order.verify(replies).enqueue();
        order.verify(delivery).deliver();
        // 시연 옵션이 꺼져 있으면 모의 PG 고객 환불 결과를 만들지 않는다.
        verify(mockPgRefund, never()).generateResults();
    }

    @Test
    void recheckFailureDoesNotStopStatementRemittanceOrRefund() {
        when(trades.collectNewOrders(eq(100L), any())).thenReturn(100L);
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(200L);
        when(trades.recheckOpenOrders()).thenThrow(new IllegalStateException("원천 조회 실패"));

        scheduler.collect();

        verify(trades).recheckOpenPayments();
        verify(batches).collect();
        verify(remittances).collect();
        verify(refunds).collectRequests();
    }

    @Test
    void refundFailureDoesNotStopLaterRefundSteps() {
        when(trades.collectNewOrders(eq(100L), any())).thenReturn(100L);
        when(trades.collectNewPayments(eq(200L), any())).thenReturn(200L);
        org.mockito.Mockito.doThrow(new IllegalStateException("원천 조회 실패")).when(refunds).collectRequests();

        scheduler(true).collect();

        verify(refunds, org.mockito.Mockito.times(2)).collectResults();
        verify(replies).enqueue();
        verify(delivery).deliver();
        verify(mockPgRefund).generateResults();
    }
}
