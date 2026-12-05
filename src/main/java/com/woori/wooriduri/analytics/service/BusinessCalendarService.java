/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 날짜별 진행 기록으로 대시보드의 업무일 8칸, 지급까지 끝난 마지막 업무일, 날짜별 지급 처리 구간을 정합니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.external.dto.DemoProgressResponse;
import com.woori.wooriduri.external.service.DemoFlowService;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BusinessCalendarService {
    static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int DAYS = 8;
    private static final int STEPS = DemoFlowService.Step.values().length;

    /** state: DONE · RUNNING · NEXT · PENDING. window는 그날 ④ 지급 처리 구간(UTC)이며 없으면 null. */
    public record Day(LocalDate date, boolean weekend, int stepsDone, String state, LocalDateTime from, LocalDateTime to) {}
    public record Calendar(LocalDate businessDate, LocalDate nextDate, String nextStep, List<Day> days) {
        public Optional<Day> day(LocalDate date) {
            return days.stream().filter(d -> d.date().equals(date)).findFirst();
        }
    }

    private final DemoFlowService flow;
    private final Clock clock;

    @Autowired
    public BusinessCalendarService(DemoFlowService flow) {
        this(flow, Clock.systemUTC());
    }

    BusinessCalendarService(DemoFlowService flow, Clock clock) {
        this.flow = flow;
        this.clock = clock;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 날짜 버튼 시작일부터 8일을 칸으로 만들고 각 날의 완료 단계 수와 지급 처리 구간을 붙입니다.
     *       날짜 버튼을 쓰지 않으면(자동 처리) 오늘까지의 한국 날짜 8일을 씁니다.
     */
    public Calendar calendar() {
        DemoProgressResponse progress = flow.progress();
        LocalDate today = LocalDate.now(clock.withZone(KOREA));
        if (!progress.enabled() || progress.startDate() == null) {
            var days = new ArrayList<Day>();
            boolean auto = !progress.enabled();
            for (int i = DAYS - 1; i >= 0; i--) {
                LocalDate date = today.minusDays(i);
                days.add(auto ? new Day(date, weekend(date), STEPS, "DONE", startOf(date), startOf(date.plusDays(1)))
                    : new Day(date, weekend(date), 0, "PENDING", null, null));
            }
            return new Calendar(auto ? today : null, null, null, days);
        }
        var days = new ArrayList<Day>();
        LocalDate businessDate = null;
        for (int i = 0; i < DAYS; i++) {
            LocalDate date = progress.startDate().plusDays(i);
            int done = (int) progress.completed().stream().filter(c -> c.date().equals(date)).count();
            String state = done >= STEPS ? "DONE" : done > 0 ? "RUNNING"
                : date.equals(progress.nextDate()) ? "NEXT" : "PENDING";
            if (done >= STEPS) businessDate = date;
            LocalDateTime from = null;
            LocalDateTime to = null;
            var window = flow.payoutWindow(date);
            if (window.from() != null && window.to() != null) {
                from = utc(window.from());
                to = utc(window.to());
            }
            days.add(new Day(date, weekend(date), done, state, from, to));
        }
        return new Calendar(businessDate, progress.nextDate(), progress.nextStep(), days);
    }

    /** 주말이면 그 전 금요일. 처리 지연은 은행이 송금한 마지막 영업일을 기준으로 본다. */
    static LocalDate lastBankDay(LocalDate date) {
        LocalDate day = date;
        while (weekend(day)) day = day.minusDays(1);
        return day;
    }

    static boolean weekend(LocalDate date) {
        return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /** 한국 날짜 0시를 UTC로. */
    static LocalDateTime startOf(LocalDate date) {
        return LocalDateTime.ofInstant(date.atStartOfDay(KOREA).toInstant(), ZoneOffset.UTC);
    }

    static LocalDate koreanDate(LocalDateTime utc) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(KOREA).toLocalDate();
    }

    public String now() {
        return Instant.now(clock).toString();
    }

    private static LocalDateTime utc(String instant) {
        return LocalDateTime.ofInstant(Instant.parse(instant), ZoneOffset.UTC);
    }
}
