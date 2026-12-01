/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 실행 옵션이 켜지면 PG 합산 정산명세를 한 번 수집합니다.
 */
package com.woori.wooriduri.external;

import com.woori.wooriduri.external.service.PgBatchImportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 명세 수집 옵션을 켰을 때 한 번 수집한다. */
@Component
// 이 옵션을 지정한 실행에서만 수집기를 등록한다.
@ConditionalOnProperty(name = "app.external.pg-batch-import.enabled", havingValue = "true")
public class PgBatchImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(PgBatchImportRunner.class);
    private final PgBatchImportService service;

    public PgBatchImportRunner(PgBatchImportService service) {
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) {
        var result = service.collect();
        log.info("PG 합산 명세 수집 완료: 반영 {}, 거절 {}, 건너뜀 {}",
            result.applied(), result.rejected(), result.skipped());
    }
}
