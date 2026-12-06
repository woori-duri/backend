/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 옵션이 켜지면 매일 정해진 시각과 서버 기동 시에 모의 PG가 마감 시각이 지난 모든 미정산 날짜를 하루 한 번씩 마감·송금합니다.
 */
package com.woori.wooriduri.external;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import com.woori.wooriduri.external.service.MockPgSettlementService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * 스케줄 시각에 서버가 꺼져 있으면 그 실행은 사라진다. 다음 실행이나 서버 기동 때 놓친 날짜를 함께 마감한다.
 * 송금 전문은 대외계 자동 수집이 다음 주기에 받아 계정계 입금까지 반영한다.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.external.mock-pg-settlement.scheduled", havingValue = "true")
public class MockPgSettlementScheduler {
    private static final Logger log = LoggerFactory.getLogger(MockPgSettlementScheduler.class);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");
    /** 따라잡기 제한이 없을 때의 조회 시작일. 원천 결제는 이보다 오래되지 않는다. */
    private static final LocalDate EARLIEST_DAY = LocalDate.of(2000, 1, 1);

    private final MockPgSettlementService service;
    private final CronExpression cron;
    private final int catchUpDays;
    private final Clock clock;

    @Autowired
    public MockPgSettlementScheduler(MockPgSettlementService service,
            @Value("${app.external.mock-pg-settlement.cron:0 0 5 * * *}") String cron,
            @Value("${app.external.mock-pg-settlement.catch-up-days:0}") int catchUpDays) {
        this(service, cron, catchUpDays, Clock.system(BUSINESS_ZONE));
    }

    MockPgSettlementScheduler(MockPgSettlementService service, String cron, int catchUpDays, Clock clock) {
        this.service = service;
        this.cron = CronExpression.parse(cron);
        this.catchUpDays = catchUpDays;
        this.clock = clock;
    }

    @Scheduled(cron = "${app.external.mock-pg-settlement.cron:0 0 5 * * *}", zone = "Asia/Seoul")
    public void onSchedule() {
        settleClosedDays();
    }

    /** 같은 기동에서 대외계 마감 수집(@Order 2)이 이번 송금 전문을 읽을 수 있게 먼저 실행한다. */
    @EventListener(ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(1)
    public void onStartup() {
        settleClosedDays();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 가장 최근 마감 시각 이전의 미정산 날짜를 오래된 순서로 마감하며, 일수 제한을 준 경우에만 그 기간으로 좁힙니다.
     */
    void settleClosedDays() {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(BUSINESS_ZONE));
        ZonedDateTime lastClose = lastCloseAtOrBefore(now);
        if (lastClose == null) {
            return;
        }
        // 05:00 마감이면 그 날짜의 전날까지가 대상이다. 마감 시각 전에 기동하면 어제는 아직 마감하지 않는다.
        LocalDate toExclusive = lastClose.toLocalDate();
        // 기본(0 이하)은 제한 없이 지난 미정산 날짜를 모두 마감한다. 양수를 주면 최근 그 일수까지만 따라잡는다.
        LocalDate fromInclusive = catchUpDays > 0 ? toExclusive.minusDays(catchUpDays) : EARLIEST_DAY;
        for (LocalDate day : service.unsettledDays(fromInclusive, toExclusive)) {
            try {
                var result = service.settle(day);
                log.info("모의 PG 일일 마감 ({}): 배치 {}, 결제 {}, 송금 총액 {}, 잔액 부족 {}", day, result.batches(),
                    result.payments(), result.amount().toPlainString(), result.insufficient());
            } catch (RuntimeException exception) {
                // 실패한 날짜는 다음 실행에서 다시 대상이 된다. 이미 마감한 배치는 다시 만들지 않는다.
                log.error("모의 PG 일일 마감 실패 ({})", day, exception);
            }
        }
    }

    /** cron이 현재 시각 이전에 마지막으로 실행되었어야 하는 시각. 최근 8일 안에 없으면 null. */
    private ZonedDateTime lastCloseAtOrBefore(ZonedDateTime now) {
        ZonedDateTime last = null;
        ZonedDateTime next = cron.next(now.minusDays(8));
        while (next != null && !next.isAfter(now)) {
            last = next;
            next = cron.next(next);
        }
        return last;
    }
}
