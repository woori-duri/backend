/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 시연 버튼에서 정산계의 대사·계산·승인과 지급을 순서대로 실행합니다.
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

    public DemoSettlementService(TradeReconciliationService trades, SettlementRequestService requests,
            SettlementEligibilityService eligibility, SettlementCalculationService calculation,
            SettlementScheduleService schedule, SettlementApprovalService approval,
            PgFundingReconciliationService funding, SettlementPayoutCheckService checks,
            SettlementPayoutDispatchService dispatch, CoreTransferService transfers,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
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
     * 날짜: 2026-12-04
     * 기능: PG 입금을 대사한 뒤 고른 날짜까지 지급 예정일이 된 승인 건만 송금합니다.
     */
    public DemoPayoutResponse pay(LocalDate date) {
        LocalDateTime asOf = endOfDay(date);
        funding.reconcilePending();
        checks.checkPending(asOf);
        BigDecimal before = transferred();
        var result = transfers.withPayoutAsOf(asOf, () -> dispatch.dispatchPayable(asOf));
        // 예정일 전이라 막힌 지시는 대기 상태로 남아 다음 날짜의 지급에서 다시 시도된다.
        int blocked = result.blockedItems() + result.failedInstructions() - result.reasons().getOrDefault(NOT_DUE, 0);
        log.info("시연 지급 완료: 날짜 {}, 송금 {}건, 막힘 {}건, 사유 {}", date, result.paidInstructions(), blocked, result.reasons());
        return new DemoPayoutResponse(date, result.paidInstructions(),
            transferred().subtract(before).toPlainString(), blocked);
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
