/**
 * 담당자: 김다윤
 * 날짜: 2026-12-01
 * 기능: 주문·PG 결제 대사의 정상·대기·불일치 판정을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.woori.wooriduri.settlement.repository.TradeReconciliationRepository.Trade;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class TradeReconciliationServiceTest {
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 정상 승인과 양쪽 취소 완료 거래만 일치로 판정합니다.
     */
    @Test
    void matchesActiveAndCanceledTrades() {
        var active = trade(10L, "PLATFORM", "ORDER", "COMPLETED", "APPROVED", "NONE", 100, 100, 0, 0, 1);
        var refundRequested = trade(10L, "PLATFORM", "ORDER", "COMPLETED", "APPROVED", "REQUESTED", 100, 100, 0, 0, 1);
        var canceled = trade(10L, "PLATFORM", "ORDER", "CANCELED", "CANCELED", "CONFIRMED", 100, 100, 100, 100, 1);

        assertEquals("MATCHED", TradeReconciliationService.decide(active).status());
        assertEquals(10L, TradeReconciliationService.decide(active).paymentRecordId());
        assertNull(TradeReconciliationService.decide(active).reason());
        assertEquals("MATCHED", TradeReconciliationService.decide(refundRequested).status());
        assertEquals("MATCHED", TradeReconciliationService.decide(canceled).status());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 미도착 결제와 중복 참조를 지급 가능한 대사로 취급하지 않습니다.
     */
    @Test
    void waitsForMissingPaymentAndRejectsSharedReference() {
        var missing = trade(null, null, null, "PAID", null, "NONE", 100, 0, 0, 0, 1);
        var shared = trade(10L, "PLATFORM", "ORDER", "PAID", "APPROVED", "NONE", 100, 100, 0, 0, 2);

        assertEquals("WAITING_DATA", TradeReconciliationService.decide(missing).status());
        assertEquals("MISMATCHED", TradeReconciliationService.decide(shared).status());
        assertNull(TradeReconciliationService.decide(shared).paymentRecordId());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 결제의 주문번호·금액·취소 상태가 다르면 각각 근거를 남깁니다.
     */
    @Test
    void recordsIdentityAmountAndStatusDifferences() {
        assertEquals("TRADE_IDENTITY_MISMATCH", TradeReconciliationService.decide(
            trade(10L, "PLATFORM", "OTHER", "PAID", "APPROVED", "NONE", 100, 100, 0, 0, 1)).reason());
        assertEquals("PAYMENT_AMOUNT_MISMATCH", TradeReconciliationService.decide(
            trade(10L, "PLATFORM", "ORDER", "PAID", "APPROVED", "NONE", 100, 90, 0, 0, 1)).reason());
        assertEquals("TRADE_STATUS_MISMATCH", TradeReconciliationService.decide(
            trade(10L, "PLATFORM", "ORDER", "CANCELED", "APPROVED", "CONFIRMED", 100, 100, 100, 0, 1)).reason());
        assertEquals("CANCELED_AMOUNT_MISMATCH", TradeReconciliationService.decide(
            trade(10L, "PLATFORM", "ORDER", "CANCELED", "CANCELED", "CONFIRMED", 100, 100, 100, 0, 1)).reason());
    }

    private static Trade trade(Long paymentId, String paymentPlatform, String paymentOrder,
                               String orderStatus, String paymentStatus, String cancelStatus,
                               long orderAmount, long paymentAmount, long canceledAmount,
                               long paymentCanceledAmount, long referenceCount) {
        return new Trade(1L, paymentId, "PLATFORM", "ORDER", "PAYMENT", paymentPlatform,
            paymentOrder, "KRW", "KRW", orderStatus, paymentStatus, cancelStatus,
            BigDecimal.valueOf(orderAmount), paymentId == null ? null : BigDecimal.valueOf(paymentAmount),
            BigDecimal.valueOf(canceledAmount), paymentId == null ? null : BigDecimal.valueOf(paymentCanceledAmount),
            referenceCount, "{}");
    }
}
