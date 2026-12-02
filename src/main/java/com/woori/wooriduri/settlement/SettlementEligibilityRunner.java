/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 실행 옵션이 켜지면 기존 정산 항목의 계약별 자격 판정만 한 번 수행합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.SettlementEligibilityService;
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

    public SettlementEligibilityRunner(SettlementEligibilityService service) {
        this.service = service;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 기존 정산 항목의 자격을 판정하고 심사한 항목 수를 기록합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        int checked = service.evaluatePending();
        log.info("정산 자격 판정 완료: {}건", checked);
    }
}
