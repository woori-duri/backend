/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 서버가 켜질 때, 결제 승인 기준으로 먼저 승인된 미지급 항목을 "정산은 서비스 이용 완료 후" 규칙에 맞게 한 번 정리해, 이미 만들어진 DB도 별도 작업 없이 맞춰지게 합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementUsageRealignRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettlementUsageRealignService implements InitializingBean {
    private static final Logger log = LoggerFactory.getLogger(SettlementUsageRealignService.class);
    private final SettlementUsageRealignRepository repository;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public SettlementUsageRealignService(SettlementUsageRealignRepository repository,
            @Qualifier("bankDataSource") DataSource dataSource) {
        this(repository, new TransactionTemplate(new JdbcTransactionManager(dataSource)), Clock.systemUTC());
    }

    SettlementUsageRealignService(SettlementUsageRealignRepository repository, TransactionTemplate transaction, Clock clock) {
        this.repository = repository;
        this.transaction = transaction;
        this.clock = clock;
    }

    public record Result(int reverted, int rescheduled) {}

    @Override
    public void afterPropertiesSet() {
        try {
            var result = realign();
            if (result.reverted() + result.rescheduled() > 0)
                log.info("이용 완료 기준 정리: 이용 대기로 되돌림 {}건, 지급일 재계산 {}건", result.reverted(), result.rescheduled());
        } catch (RuntimeException error) {
            // 정리에 실패해도 서버는 켜진다. 지급 점검이 이용 완료를 따로 확인하므로 이용 전 지급은 일어나지 않는다.
            log.error("이용 완료 기준 정리에 실패했습니다. 원인: {}", error.getClass().getSimpleName());
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 한 트랜잭션에서 이용 전 승인 항목은 이용 대기로 되돌리고, 이용 완료 항목은 이용 완료 시각 + 계약 일수로 지급일을 다시 계산합니다. 이미 맞는 항목은 건드리지 않습니다.
     */
    public Result realign() {
        return transaction.execute(tx -> {
            var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            int reverted = repository.revertToUsageWait(repository.findUnusedApproved(), now);
            int rescheduled = 0;
            for (var row : repository.findMisalignedCompleted()) {
                try {
                    var schedule = SettlementScheduleService.calculate(row.qualifiedAt(), row.cycle());
                    rescheduled += repository.saveReschedule(row, schedule.date(), schedule.utcTime(), now);
                } catch (IllegalArgumentException invalidCycle) {
                    log.warn("정산 항목 {}의 지급 주기 설정이 올바르지 않아 지급일을 다시 계산하지 못했습니다.", row.id());
                }
            }
            return new Result(reverted, rescheduled);
        });
    }
}
