/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 날짜 버튼에서 정산계의 대사·계산·승인과 지급을 순서대로 실행하고, 지급 단계에서 환불 승인·고객 환불 결과 수집까지 함께 처리합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import com.woori.wooriduri.corebank.service.CoreTransferService;
import com.woori.wooriduri.external.dto.DemoPayoutResponse;
import com.woori.wooriduri.external.dto.DemoSettleResponse;
import com.woori.wooriduri.settlement.service.PgFundingReconciliationService;
import com.woori.wooriduri.settlement.service.SettlementApprovalService;
import com.woori.wooriduri.settlement.service.SettlementCalculationService;
import com.woori.wooriduri.settlement.service.SettlementEligibilityService;
import com.woori.wooriduri.settlement.service.SettlementPayoutCheckService;
import com.woori.wooriduri.settlement.service.SettlementPayoutDispatchService;
import com.woori.wooriduri.settlement.service.SettlementRefundApprovalService;
import com.woori.wooriduri.settlement.service.SettlementRequestService;
import com.woori.wooriduri.settlement.service.SettlementScheduleService;
import com.woori.wooriduri.settlement.service.TradeReconciliationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 업무 규칙은 정산계와 계정계에 있고 여기서는 정산계 실행 옵션과 같은 순서로 호출만 한다. */
@Service
public class DemoSettlementService {
    private static final Logger log = LoggerFactory.getLogger(DemoSettlementService.class);
    /** 계정계가 지급 예정일 전인 지시를 막을 때 쓰는 코드. */
    private static final String NOT_DUE = "PAYOUT_NOT_DUE";

    private final TradeReconciliationService trades;
    private final SettlementRequestService requests;
    private final SettlementEligibilityService eligibility;
    private final SettlementCalculationService calculation;
    private final SettlementScheduleService schedule;
    private final SettlementApprovalService approval;
    private final PgFundingReconciliationService funding;
    private final SettlementPayoutCheckService checks;
    private final SettlementPayoutDispatchService dispatch;
    private final CoreTransferService transfers;
    private final JdbcTemplate bank;
    private final SettlementRefundApprovalService refundApproval;
    private final ExternalRefundReplyService refundReplies;
    private final ExternalRefundDeliveryService refundDelivery;
    private final MockPgCustomerRefundService mockPgRefund;
    private final ExternalRefundImportService refundResults;

    public DemoSettlementService(TradeReconciliationService trades, SettlementRequestService requests,
            SettlementEligibilityService eligibility, SettlementCalculationService calculation,
            SettlementScheduleService schedule, SettlementApprovalService approval,
            PgFundingReconciliationService funding, SettlementPayoutCheckService checks,
            SettlementPayoutDispatchService dispatch, CoreTransferService transfers,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank, SettlementRefundApprovalService refundApproval,
            ExternalRefundReplyService refundReplies, ExternalRefundDeliveryService refundDelivery,
            MockPgCustomerRefundService mockPgRefund, ExternalRefundImportService refundResults) {
        this.trades = trades;
        this.requests = requests;
        this.eligibility = eligibility;
        this.calculation = calculation;
        this.schedule = schedule;
        this.approval = approval;
        this.funding = funding;
        this.checks = checks;
        this.dispatch = dispatch;
        this.transfers = transfers;
        this.bank = bank;
        this.refundApproval = refundApproval;
        this.refundReplies = refundReplies;
        this.refundDelivery = refundDelivery;
        this.mockPgRefund = mockPgRefund;
        this.refundResults = refundResults;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 수집된 거래를 대사해 정산 금액과 지급 예정일을 계산하고 자동 승인합니다. 돈은 보내지 않습니다.
     */
    public DemoSettleResponse settle(LocalDate date) {
        LocalDateTime asOf = endOfDay(date);
        trades.reconcile();
        requests.reconnectMissingContracts();
        int items = requests.createDailyRequests(date).items();
        eligibility.evaluatePending(asOf);
        int calculated = calculation.calculatePending(asOf);
        schedule.schedulePending();
        var approved = approval.approvePending(asOf);
        log.info("시연 정산 완료: 날짜 {}, 신규 {}건, 계산 {}건, 승인 {}건, 보류 {}건", date, items, calculated,
            approved.approved(), approved.held());
        return new DemoSettleResponse(date, items, calculated, approved.approved(), approved.held());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: PG 입금을 대사한 뒤 고른 날짜까지 지급 예정일이 된 승인 건만 송금하고, 이어서 환불을 처리합니다.
     *       토·일은 은행이 송금하지 않으므로 입금 대사만 하고 송금·환불은 다음 영업일 지급으로 넘깁니다.
     */
    public DemoPayoutResponse pay(LocalDate date) {
        LocalDateTime asOf = endOfDay(date);
        funding.reconcilePending();
        if (isWeekend(date)) {
            log.info("시연 지급 건너뜀: 날짜 {}는 주말이라 송금·환불을 다음 영업일로 넘깁니다.", date);
            return new DemoPayoutResponse(date, 0, "0", 0, 0, 0, "0");
        }
        checks.checkPending(asOf);
        BigDecimal before = transferred();
        var result = transfers.withPayoutAsOf(asOf, () -> dispatch.dispatchPayable(asOf));
        // 예정일 전이라 막힌 지시는 대기 상태로 남아 다음 날짜의 지급에서 다시 시도된다.
        int blocked = result.blockedItems() + result.failedInstructions() - result.reasons().getOrDefault(NOT_DUE, 0);
        log.info("시연 지급 완료: 날짜 {}, 송금 {}건, 막힘 {}건, 사유 {}", date, result.paidInstructions(), blocked, result.reasons());
        RefundResult refund;
        try {
            refund = refund();
        } catch (RuntimeException e) {
            // 송금은 이미 끝났으므로 환불 처리 실패로 지급 단계를 실패시키지 않는다. 다음 지급 때 다시 처리된다.
            log.warn("환불 처리 실패: {}", e.getMessage());
            refund = new RefundResult(0, 0, BigDecimal.ZERO);
        }
        return new DemoPayoutResponse(date, result.paidInstructions(),
            transferred().subtract(before).toPlainString(), blocked,
            refund.approved(), refund.completed(), refund.amount().toPlainString());
    }

    private record RefundResult(int approved, int completed, BigDecimal amount) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 미입금·미지급 환불을 승인해 플랫폼·PG에 회신하고, PG의 고객 환불 결과를 받아 환불 완료로 바꾼 뒤 완료 회신까지 보냅니다.
     *       은행 돈은 움직이지 않습니다(PG가 은행에 보내지 않은 돈을 PG가 고객에게 돌려줌).
     */
    private RefundResult refund() {
        long doneBefore = completedRefunds();
        BigDecimal amountBefore = completedRefundAmount();
        int approved = refundApproval.approveUnremitted();
        refundReplies.enqueue();
        refundDelivery.deliver();
        // 날짜 버튼은 상대 PG 역할도 함께 하므로, 승인 회신을 받은 PG의 고객 환불 결과를 여기서 만든다.
        mockPgRefund.generateResults();
        refundResults.collectResults();
        refundReplies.enqueue();
        refundDelivery.deliver();
        int completed = (int) (completedRefunds() - doneBefore);
        log.info("환불 처리: 승인 {}건, 고객 환불 완료 {}건", approved, completed);
        return new RefundResult(approved, completed, completedRefundAmount().subtract(amountBefore));
    }

    private long completedRefunds() {
        return bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_refund WHERE status = 'COMPLETED'",
            Long.class);
    }

    private BigDecimal completedRefundAmount() {
        return bank.queryForObject(
            "SELECT COALESCE(SUM(amount), 0) FROM bank_settlement_db.settlement_refund WHERE status = 'COMPLETED'",
            BigDecimal.class);
    }

    /** 은행이 송금하지 않는 토·일인지 확인한다. 지급일 계산(SettlementScheduleService)과 같은 기준이다. */
    static boolean isWeekend(LocalDate date) {
        return date.getDayOfWeek() == java.time.DayOfWeek.SATURDAY || date.getDayOfWeek() == java.time.DayOfWeek.SUNDAY;
    }

    /** 고른 한국 날짜의 마지막 시각을 DB 기준인 UTC로 바꾼다. */
    private static LocalDateTime endOfDay(LocalDate date) {
        return date.plusDays(1).atStartOfDay().minusHours(9).minus(1, ChronoUnit.MILLIS);
    }

    private BigDecimal transferred() {
        return bank.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM bank_core_db.core_transfer WHERE status = 'SUCCEEDED'",
            BigDecimal.class);
    }
}
