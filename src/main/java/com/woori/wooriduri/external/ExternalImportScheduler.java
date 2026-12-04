/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 옵션이 켜지면 매일 마감 시각과 서버 기동 시에 현재 한국 시간 기준으로 대외계 마감 수집을 하루 한 번 실행합니다.
 */
package com.woori.wooriduri.external;

import java.time.LocalDateTime;
import java.time.ZoneId;

import com.woori.wooriduri.external.service.ExternalDailyImportService;
import com.woori.wooriduri.external.service.ExternalJobBusyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 거래 데이터는 PG 마감(기본 05:00) 뒤 하루 한 번 수집해 정산계가 같은 기준 시점의 데이터로 정산하게 한다.
 * 수집 단계는 ExternalDailyImportService에 있으며, 시연 화면의 수집 버튼도 같은 메서드를 호출한다.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.external.auto-import.enabled", havingValue = "true")
public class ExternalImportScheduler {
    private static final Logger log = LoggerFactory.getLogger(ExternalImportScheduler.class);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");

    private final ExternalDailyImportService daily;

    public ExternalImportScheduler(ExternalDailyImportService daily) {
        this.daily = daily;
    }

    @Scheduled(cron = "${app.external.auto-import.cron:0 10 5 * * *}", zone = "Asia/Seoul")
    public void onSchedule() {
        run();
    }

    /** 마감 시각에 서버가 꺼져 있었던 경우를 위해 기동 시에도 수집한다. 모의 PG 마감(@Order 1) 뒤에 실행한다. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void onStartup() {
        run();
    }

    private void run() {
        try {
            daily.collect(LocalDateTime.now(BUSINESS_ZONE));
        } catch (ExternalJobBusyException exception) {
            // 시연 버튼 등으로 이미 수집 중이면 이번 실행은 건너뛴다. 같은 데이터는 그 실행이 처리한다.
            log.info("대외계 마감 수집이 이미 실행 중이라 이번 예약 실행을 건너뜁니다.");
        }
    }
}
