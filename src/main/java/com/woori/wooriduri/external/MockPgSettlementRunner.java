/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 실행 옵션이 켜지면 필요 시 PG 시작 재원을 적재하고 지정한 정산일의 모의 PG 정산을 다른 수집기보다 먼저 실행합니다.
 */
package com.woori.wooriduri.external;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.woori.wooriduri.external.service.MockPgSettlementService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 같은 실행에서 켠 명세·송금 수집기가 이번 전문을 읽을 수 있게 가장 먼저 실행한다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "app.external.mock-pg-settlement.enabled", havingValue = "true")
public class MockPgSettlementRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(MockPgSettlementRunner.class);
    private final MockPgSettlementService service;
    private final LocalDate day;
    private final BigDecimal openingFund;

    public MockPgSettlementRunner(MockPgSettlementService service,
            @Value("${app.external.mock-pg-settlement.date}") LocalDate day,
            @Value("${app.external.mock-pg-settlement.opening-fund-krw:0}") BigDecimal openingFund) {
        this.service = service;
        this.day = day;
        this.openingFund = openingFund;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 시작 재원은 옵션으로 금액을 준 실행에서만, 아직 적재하지 않은 PG 계좌에 한 번 넣는다.
        if (openingFund.signum() > 0) {
            log.info("PG 시작 재원 적재: 계좌 {}개, 계좌당 {}", service.loadOpeningFund(openingFund),
                openingFund.toPlainString());
        }
        var result = service.settle(day);
        log.info("모의 PG 정산 완료 ({}): 배치 {}, 결제 {}, 송금 총액 {}, 잔액 부족 {}",
            day, result.batches(), result.payments(), result.amount().toPlainString(), result.insufficient());
    }
}
