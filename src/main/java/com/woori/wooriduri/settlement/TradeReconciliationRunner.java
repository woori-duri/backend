/**
 * 담당자: 김다윤
 * 날짜: 2026-12-01
 * 기능: 실행 옵션이 켜지면 저장된 은행 거래의 주문·PG 결제 대사를 한 번 수행합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.TradeReconciliationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.settlement.trade-reconciliation.enabled", havingValue = "true")
public class TradeReconciliationRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(TradeReconciliationRunner.class);
    private final TradeReconciliationService service;

    public TradeReconciliationRunner(TradeReconciliationService service) {
        this.service = service;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 주문·결제 대사를 실행하고 상태별 결과 건수를 기록합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        var result = service.reconcile();
        log.info("주문·PG 결제 대사 완료: 일치 {}, 데이터 대기 {}, 불일치 {}, 주문 없는 PG 결제 {}",
            result.matched(), result.waitingData(), result.mismatched(), result.orphanPayments());
    }
}
