/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 실행 옵션이 켜지면 최신 거래 대사 후 일일 정산 요청을 한 번 생성합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.SettlementRequestService;
import com.woori.wooriduri.settlement.service.TradeReconciliationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.settlement.request-creation.enabled", havingValue = "true")
public class SettlementRequestRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SettlementRequestRunner.class);
    private final TradeReconciliationService reconciliation;
    private final SettlementRequestService requests;

    public SettlementRequestRunner(TradeReconciliationService reconciliation, SettlementRequestService requests) {
        this.reconciliation = reconciliation;
        this.requests = requests;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 대사를 최신화하고 정산 요청·항목의 생성 건수를 기록합니다.
     */
    @Override
    public void run(ApplicationArguments args) {
        var trades = reconciliation.reconcile();
        var result = requests.createDailyRequests();
        log.info("일일 정산 요청 생성 완료: 대사 일치 {}, 신규 요청 {}, 심사 대기 항목 {}",
            trades.matched(), result.requests(), result.items());
    }
}
