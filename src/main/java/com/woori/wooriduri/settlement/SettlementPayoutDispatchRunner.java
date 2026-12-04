/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: PG 재원 대사와 지급 검사를 갱신한 뒤 지급 가능 정산을 계정계에 전달합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.SettlementPayoutDispatchService;
import com.woori.wooriduri.settlement.service.PgFundingReconciliationService;
import com.woori.wooriduri.settlement.service.SettlementPayoutCheckService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="app.settlement.payout-dispatch.enabled",havingValue="true")
public class SettlementPayoutDispatchRunner implements ApplicationRunner {
    private static final Logger log=LoggerFactory.getLogger(SettlementPayoutDispatchRunner.class);
    private final SettlementPayoutDispatchService service;
    private final PgFundingReconciliationService funding;
    private final SettlementPayoutCheckService checks;
    public SettlementPayoutDispatchRunner(SettlementPayoutDispatchService service,
            PgFundingReconciliationService funding,SettlementPayoutCheckService checks) {
        this.service=service;this.funding=funding;this.checks=checks;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 명세 수집 이후 재원 대사와 지급 검사를 먼저 갱신하여 최신 조건으로 지급합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        var reconciled=funding.reconcilePending();
        log.info("PG 입금·명세 대사 완료: 일치 {}건, 대기 {}건, 불일치 {}건",
            reconciled.matched(),reconciled.waiting(),reconciled.mismatched());
        var checked=checks.checkPending();
        log.info("지급 가능 여부 검증 완료: 가능 {}건, 대기 {}건, 보류 {}건, 제외 {}건",
            checked.payable(),checked.waiting(),checked.held(),checked.excluded());
        var result=service.dispatchPayable();
        log.info("계정계 지급 연결 완료: 정산 {}건, 신규 지시 {}건, 이체 성공 {}건, 생성 보류 {}건, 이체 차단 {}건, 사유 {}",
            result.preparedItems(),result.createdInstructions(),result.paidInstructions(),result.blockedItems(),result.failedInstructions(),result.reasons());
    }
}
