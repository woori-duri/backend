/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 실행 옵션이 켜지면 기존 정산 항목의 계약별 자격 판정과 대상 항목의 금액·지급 예정일 계산을 한 번 수행합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.SettlementEligibilityService;
import com.woori.wooriduri.settlement.service.SettlementCalculationService;
import com.woori.wooriduri.settlement.service.SettlementScheduleService;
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

    public SettlementEligibilityRunner(SettlementEligibilityService service, SettlementCalculationService calculation,
            SettlementScheduleService schedule) {
        this.service = service;
        this.calculation = calculation;
        this.schedule = schedule;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 기존 정산 항목의 자격 판정 후 금액과 지급 예정일을 계산하고 처리 건수를 기록합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        int checked = service.evaluatePending();
        log.info("정산 자격 판정 완료: {}건", checked);
        int calculated = calculation.calculatePending();
        log.info("정산 금액 계산 완료: {}건", calculated);
        int scheduled = schedule.schedulePending();
        log.info("정산 지급 예정일 계산 완료: {}건", scheduled);
    }
}
