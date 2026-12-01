/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 실행 옵션이 켜지면 PG 모의 송금 완료 기록을 한 번 수집합니다.
 */
package com.woori.wooriduri.external;

import com.woori.wooriduri.external.service.PgRemittanceImportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 전용 옵션을 켠 실행에서 모의 송금 완료 자료를 한 번 읽는다. */
@Component
// 이 옵션을 지정한 실행에서만 수집기를 등록한다.
@ConditionalOnProperty(name = "app.external.pg-remittance-import.enabled", havingValue = "true")
public class PgRemittanceImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(PgRemittanceImportRunner.class);
    private final PgRemittanceImportService service;

    public PgRemittanceImportRunner(PgRemittanceImportService service) {
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) {
        var result = service.collect();
        log.info("PG 모의 송금 수집 완료. 접수(재수집 포함) {}, 처리 불가 {}", result.accepted(), result.rejected());
    }
}
