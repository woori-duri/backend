/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 실행 옵션이 켜지면 플랫폼 주문과 PG 결제를 한 번 수집합니다.
 */
package com.woori.wooriduri.external;

import com.woori.wooriduri.external.service.ExternalTradeImportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 수집 옵션을 지정한 실행에서 주문·결제를 한 번 읽고 처리 건수를 로그에 남긴다. */
@Component
// 이 옵션을 지정한 실행에서만 수집기를 등록한다.
@ConditionalOnProperty(name = "app.external.trade-import.enabled", havingValue = "true")
public class ExternalTradeImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ExternalTradeImportRunner.class);
    private final ExternalTradeImportService service;

    public ExternalTradeImportRunner(ExternalTradeImportService service) {
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) {
        var result = service.collect();
        log.info("대외계 거래 수집 완료: 주문 {}, PG 결제 {}", result.orders(), result.payments());
    }
}
