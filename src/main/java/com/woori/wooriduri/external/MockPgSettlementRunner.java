/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 실행 옵션이 켜지면 지정한 정산일의 모의 PG 정산을 다른 수집기보다 먼저 한 번 실행합니다.
 */
package com.woori.wooriduri.external;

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

    public MockPgSettlementRunner(MockPgSettlementService service,
            @Value("${app.external.mock-pg-settlement.date}") LocalDate day) {
        this.service = service;
        this.day = day;
    }

    @Override
    public void run(ApplicationArguments args) {
        var result = service.settle(day);
        log.info("모의 PG 정산 완료 ({}): 배치 {}, 결제 {}, 송금 총액 {}, 잔액 부족 {}",
            day, result.batches(), result.payments(), result.amount().toPlainString(), result.insufficient());
    }
}
