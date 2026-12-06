/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 날짜별 ④ 지급이 토·일에는 입금 대사만 하고 송금·환불을 하지 않는지 검증합니다.
 */
package com.woori.wooriduri.external.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.woori.wooriduri.corebank.service.CoreTransferService;
import com.woori.wooriduri.settlement.service.*;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class DemoSettlementWeekendTest {
    private final PgFundingReconciliationService funding = mock(PgFundingReconciliationService.class);
    private final SettlementPayoutCheckService checks = mock(SettlementPayoutCheckService.class);
    private final SettlementPayoutDispatchService dispatch = mock(SettlementPayoutDispatchService.class);
    private final CoreTransferService transfers = mock(CoreTransferService.class);
    private final SettlementRefundApprovalService refundApproval = mock(SettlementRefundApprovalService.class);
    private final MockPgCustomerRefundService mockPgRefund = mock(MockPgCustomerRefundService.class);
    private final JdbcTemplate bank = mock(JdbcTemplate.class);

    private final DemoSettlementService service = new DemoSettlementService(
        mock(TradeReconciliationService.class), mock(SettlementRequestService.class),
        mock(SettlementEligibilityService.class), mock(SettlementCalculationService.class),
        mock(SettlementScheduleService.class), mock(SettlementApprovalService.class),
        funding, checks, dispatch, transfers, bank, refundApproval,
        mock(ExternalRefundReplyService.class), mock(ExternalRefundDeliveryService.class),
        mockPgRefund, mock(ExternalRefundImportService.class));

    @Test void saturdayAndSundayOnlyReconcileDeposits() {
        for (LocalDate day : new LocalDate[] {LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6)}) {
            var result = service.pay(day);
            assertEquals(0, result.payouts());
            assertEquals(0, result.refundsCompleted());
        }
        verify(funding, times(2)).reconcilePending();
        verifyNoInteractions(checks, dispatch, transfers, refundApproval, mockPgRefund);
    }

    @Test void weekdayIsNotWeekend() {
        assertFalse(DemoSettlementService.isWeekend(LocalDate.of(2026, 12, 4)));
        assertFalse(DemoSettlementService.isWeekend(LocalDate.of(2026, 12, 7)));
        assertTrue(DemoSettlementService.isWeekend(LocalDate.of(2026, 12, 5)));
    }
}
