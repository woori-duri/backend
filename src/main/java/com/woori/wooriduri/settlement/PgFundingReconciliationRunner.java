/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 명시적으로 활성화한 실행에서 PG 입금·명세 대사와 결제별 재원 연결을 수행합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.PgFundingReconciliationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(100)
@ConditionalOnProperty(name="app.settlement.pg-funding-reconciliation.enabled",havingValue="true")
public class PgFundingReconciliationRunner implements ApplicationRunner {
    private static final Logger log=LoggerFactory.getLogger(PgFundingReconciliationRunner.class);
    private final PgFundingReconciliationService service;
    public PgFundingReconciliationRunner(PgFundingReconciliationService service) { this.service=service; }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미완료 PG 명세를 대사하고 계좌 정보 없이 결과 건수를 기록합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        var result=service.reconcilePending();
        log.info("PG 입금·명세 대사 완료: 일치 {}건, 대기 {}건, 불일치 {}건",result.matched(),result.waiting(),result.mismatched());
    }
}
