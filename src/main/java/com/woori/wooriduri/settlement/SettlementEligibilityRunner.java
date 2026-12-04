/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 계약 미연결 항목을 복구한 뒤 정산 자격·계산·일정·승인·지급 검사를 순차 실행합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.SettlementEligibilityService;
import com.woori.wooriduri.settlement.service.SettlementRequestService;
import com.woori.wooriduri.settlement.service.SettlementCalculationService;
import com.woori.wooriduri.settlement.service.SettlementScheduleService;
import com.woori.wooriduri.settlement.service.SettlementApprovalService;
import com.woori.wooriduri.settlement.service.SettlementPayoutCheckService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.settlement.eligibility.enabled", havingValue = "true")
public class SettlementEligibilityRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SettlementEligibilityRunner.class);
    private final SettlementEligibilityService service;
    private final SettlementCalculationService calculation;
    private final SettlementScheduleService schedule;
    private final SettlementApprovalService approval;
    private final SettlementPayoutCheckService payoutCheck;
    private final SettlementRequestService requests;

    public SettlementEligibilityRunner(SettlementEligibilityService service, SettlementCalculationService calculation,
            SettlementScheduleService schedule, SettlementApprovalService approval, SettlementPayoutCheckService payoutCheck,
            SettlementRequestService requests) {
        this.service = service;
        this.calculation = calculation;
        this.schedule = schedule;
        this.approval = approval;
        this.payoutCheck = payoutCheck;
        this.requests = requests;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 단일 승인 계약을 재연결하고 기존 정산 항목의 자격부터 지급 가능 여부까지 검증합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        int recovered=timed("계약 재연결",requests::reconnectMissingContracts);
        log.info("계약 미연결 정산 복구 완료: {}건",recovered);
        int checked = timed("정산 자격 판정", service::evaluatePending);
        log.info("정산 자격 판정 완료: {}건", checked);
        int calculated = timed("정산 금액 계산", calculation::calculatePending);
        log.info("정산 금액 계산 완료: {}건", calculated);
        int scheduled = timed("정산 지급 예정일 계산", schedule::schedulePending);
        log.info("정산 지급 예정일 계산 완료: {}건", scheduled);
        var result = timed("정산 승인", approval::approvePending);
        log.info("정산 승인 완료: 승인 {}건, 보류 {}건", result.approved(), result.held());
        var checks = timed("지급 가능 여부 검증", payoutCheck::checkPending);
        log.info("지급 가능 여부 검증 완료: 가능 {}건, 대기 {}건, 보류 {}건, 제외 {}건",
            checks.payable(), checks.waiting(), checks.held(), checks.excluded());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 각 단계의 성공·실패 시 소요 시간을 기록해 실제 DB 병목을 구분합니다.
     */
    private <T> T timed(String stage, java.util.function.Supplier<T> action) {
        long started=System.nanoTime();
        try {
            return action.get();
        } finally {
            log.info("{} 소요 시간: {}ms",stage,(System.nanoTime()-started)/1_000_000);
        }
    }

}
