/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 수집된 거래의 대사부터 지급까지 기존 정산 서비스를 순차 실행합니다.
 */
package com.woori.wooriduri.settlement.service;

import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class SettlementPipelineService {
    private static final Logger log = LoggerFactory.getLogger(SettlementPipelineService.class);
    private final TradeReconciliationService trades;
    private final SettlementRequestService requests;
    private final SettlementEligibilityService eligibility;
    private final SettlementCalculationService calculation;
    private final SettlementScheduleService schedule;
    private final SettlementApprovalService approval;
    private final PgFundingReconciliationService funding;
    private final SettlementPayoutCheckService checks;
    private final SettlementPayoutDispatchService dispatch;
    private final ReentrantLock running = new ReentrantLock();

    public SettlementPipelineService(TradeReconciliationService trades, SettlementRequestService requests,
            SettlementEligibilityService eligibility, SettlementCalculationService calculation,
            SettlementScheduleService schedule, SettlementApprovalService approval,
            PgFundingReconciliationService funding, SettlementPayoutCheckService checks,
            SettlementPayoutDispatchService dispatch) {
        this.trades = trades;
        this.requests = requests;
        this.eligibility = eligibility;
        this.calculation = calculation;
        this.schedule = schedule;
        this.approval = approval;
        this.funding = funding;
        this.checks = checks;
        this.dispatch = dispatch;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 같은 프로세스의 중복 실행을 건너뛰고 단계 실패 시 중단하여 다음 실행에서 미완료 건을 재처리합니다.
     */
    public boolean processPending() {
        if (!running.tryLock()) return false;
        try {
            // 전체 트랜잭션을 만들지 않고 각 서비스의 기존 확정·재실행 경계를 유지한다.
            stage("TRADE_RECONCILIATION", () -> trades.reconcile());
            // 요청 생성 서비스가 계약 미연결 항목의 복구도 함께 처리한다.
            stage("REQUEST_CREATION", () -> requests.createDailyRequests());
            stage("ELIGIBILITY", () -> eligibility.evaluatePending());
            stage("CALCULATION", () -> calculation.calculatePending());
            stage("SCHEDULE", () -> schedule.schedulePending());
            stage("APPROVAL", () -> approval.approvePending());
            stage("FUNDING_RECONCILIATION", () -> funding.reconcilePending());
            stage("PAYOUT_CHECK", () -> checks.checkPending());
            stage("PAYOUT_DISPATCH", () -> dispatch.dispatchPayable());
            return true;
        } finally {
            running.unlock();
        }
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 단계 이름과 소요 시간만 기록하고 오류 원문에 포함될 수 있는 접속 정보는 출력하지 않습니다.
     */
    private void stage(String name, Runnable action) {
        long started = System.nanoTime();
        try {
            action.run();
            log.info("정산 자동 처리 단계 완료: {}, {}ms", name, (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException exception) {
            log.error("정산 자동 처리 단계 실패: {}, 오류 유형 {}", name, exception.getClass().getSimpleName());
            throw exception;
        }
    }
}
