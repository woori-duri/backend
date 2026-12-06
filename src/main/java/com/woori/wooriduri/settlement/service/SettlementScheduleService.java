/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 자격 확정일과 계약의 달력일·영업일 및 휴일 설정으로 지급 일정을 산정합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementScheduleRepository;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class SettlementScheduleService {
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final ObjectMapper JSON = new ObjectMapper();
    private final SettlementScheduleRepository repository;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public SettlementScheduleService(SettlementScheduleRepository repository,
            @Qualifier("bankDataSource") DataSource dataSource) {
        this(repository,new TransactionTemplate(new JdbcTransactionManager(dataSource)),Clock.systemUTC());
    }

    SettlementScheduleService(SettlementScheduleRepository repository, TransactionTemplate transaction, Clock clock) {
        this.repository = repository;
        this.transaction = transaction;
        this.clock = clock;
    }

    // 담당자: 최종관 / 날짜: 2026-12-06 / 기능: 도입 전 체험(regist)이 같은 지급일 규칙을 쓰도록 계산 결과 타입을 공개합니다.
    public record Schedule(LocalDate date, LocalDateTime utcTime) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 한국 자격 날짜 다음 날부터 N일을 세고 영업일은 주말·계약 휴일을 제외합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 달력일·0일 계약도 계산한 지급일이 주말·계약 휴일이면 다음 영업일로 미룹니다. 도입 전 체험 계산도 같은 규칙을 쓰도록 공개합니다.
     * 이유: 달력일 계약에서 토·일 지급일이 생겨 은행이 주말에 송금하던 문제를 막습니다.
     */
    public static Schedule calculate(LocalDateTime qualifiedAt, String cycle) {
        if (qualifiedAt == null) throw new IllegalArgumentException("QUALIFIED_AT_MISSING");
        try {
            var rule = JSON.readTree(cycle);
            if (rule == null || !rule.isObject()) throw new IllegalArgumentException();
            var daysNode = rule.path("payout_days");
            if (!daysNode.isIntegralNumber() || !daysNode.canConvertToInt() || daysNode.intValue()<0)
                throw new IllegalArgumentException();
            int days = daysNode.intValue();
            String basis = rule.path("day_basis").asText();
            if (!"CALENDAR_DAY".equals(basis) && !"BUSINESS_DAY".equals(basis))
                throw new IllegalArgumentException();
            if (!"Asia/Seoul".equals(rule.path("timezone").asText())) throw new IllegalArgumentException();
            LocalTime time = LocalTime.parse(rule.path("payout_time").asText());
            if (time.getNano()%1_000_000 != 0) throw new IllegalArgumentException();
            var holidayNode = rule.path("holiday_dates");
            if (!holidayNode.isArray()) throw new IllegalArgumentException();
            var holidays = new HashSet<LocalDate>();
            for (var holiday : holidayNode) {
                if (!holiday.isTextual()) throw new IllegalArgumentException();
                holidays.add(LocalDate.parse(holiday.asText()));
            }
            LocalDate date = qualifiedAt.atZone(ZoneOffset.UTC).withZoneSameInstant(KOREA).toLocalDate();
            LocalDate maximum = LocalDate.of(9999,12,31);
            if (date.getYear()<1000 || days>ChronoUnit.DAYS.between(date,maximum)) throw new IllegalArgumentException();
            if ("CALENDAR_DAY".equals(basis)) {
                date = date.plusDays(days);
            } else {
                int remaining = days;
                while (remaining>0) {
                    date = date.plusDays(1);
                    if (date.isAfter(maximum)) throw new IllegalArgumentException();
                    if (isBusinessDay(date,holidays)) remaining--;
                }
            }
            // 은행은 주말·휴일에 송금하지 않으므로 계산한 날이 영업일이 아니면 다음 영업일로 미룹니다.
            while (!isBusinessDay(date,holidays)) {
                date = date.plusDays(1);
                if (date.isAfter(maximum)) throw new IllegalArgumentException();
            }
            LocalDateTime utcTime = date.atTime(time).atZone(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            if (utcTime.getYear()<1000 || utcTime.getYear()>9999) throw new IllegalArgumentException();
            return new Schedule(date,utcTime);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("SETTLEMENT_CYCLE_INVALID",e);
        }
    }

    private static boolean isBusinessDay(LocalDate date, java.util.Set<LocalDate> holidays) {
        return date.getDayOfWeek()!=DayOfWeek.SATURDAY && date.getDayOfWeek()!=DayOfWeek.SUNDAY
                && !holidays.contains(date);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 최대 백 건을 한 트랜잭션에서 잠금 재검증하고 결과를 묶음 저장하며 실패한 묶음은 롤백합니다.
     */
    public int schedulePending() {
        long after=0;
        int scheduled=0;
        while (true) {
            var ids=repository.findAfter(after);
            if (ids.isEmpty()) return scheduled;
            Integer count=transaction.execute(tx -> {
                var rows=new java.util.ArrayList<SettlementScheduleRepository.Update>();
                var failures=new java.util.ArrayList<SettlementScheduleRepository.Failure>();
                for (var input : repository.findAllLocked(ids)) {
                    var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
                    Schedule schedule;
                    try {
                        schedule=calculate(input.qualifiedAt(),input.cycle());
                    } catch (IllegalArgumentException e) {
                        failures.add(new SettlementScheduleRepository.Failure(input.id(),e.getMessage(),now));
                        continue;
                    }
                    rows.add(new SettlementScheduleRepository.Update(input,schedule.date(),schedule.utcTime(),now));
                }
                repository.failAll(failures);
                repository.saveAll(rows);
                return rows.size();
            });
            if (count!=null) scheduled+=count;
            after=ids.getLast();
        }
    }
}
