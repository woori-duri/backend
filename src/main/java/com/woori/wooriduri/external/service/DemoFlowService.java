/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 정산 운영 화면의 날짜별 단계 버튼을 날짜와 단계 순서대로 한 서버에서만 실행하게 하고, 시작일과 진행 상태·지금 실행 중인 단계, 날짜별 지급 처리 구간을 관리하며 화면에 보이는 안내 문구에 "시연"을 쓰지 않습니다.
 */
package com.woori.wooriduri.external.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.woori.wooriduri.external.dto.DemoPayoutWindowResponse;
import com.woori.wooriduri.external.dto.DemoProgressResponse;
import com.woori.wooriduri.external.dto.DemoProgressResponse.Completed;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 설정과 관계없이 한 번에 한 서버만 버튼 작업을 실행하고 날짜 순서를 검사한다.
 * 자동 마감·수집을 켠 서버만 여러 날짜가 한꺼번에 처리되므로 순서를 검사하지 않는다.
 * 진행 기록은 팀 스키마가 아닌 은행 DB의 wooriduri_demo 스키마에 둔다.
 */
@Service
public class DemoFlowService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");

    /** 한 날짜에서 눌러야 하는 버튼 순서. */
    public enum Step {
        PG_CLOSE("마감"), COLLECT("수집"), SETTLE("정산"), PAYOUT("지급");

        private final String label;

        Step(String label) {
            this.label = label;
        }
    }

    private final boolean checksOrder;
    private final JdbcTemplate bank;
    private final JdbcTemplate pg;
    private final ExternalDailyImportService daily;
    private final MockPgSettlementService mockPg;

    public DemoFlowService(@Value("${app.demo.enabled:false}") boolean demoMode,
            @Value("${app.external.auto-import.enabled:false}") boolean autoImport,
            @Value("${app.external.mock-pg-settlement.scheduled:false}") boolean autoClose,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank, @Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            ExternalDailyImportService daily, MockPgSettlementService mockPg) {
        if (demoMode && (autoImport || autoClose)) {
            // 자동 실행이 켜져 있으면 서버 기동 때 지난 날짜가 한꺼번에 처리되어 날짜별 시연을 할 수 없다.
            throw new IllegalStateException("시연 모드에서는 자동 수집과 모의 PG 자동 마감 옵션을 꺼야 합니다.");
        }
        this.checksOrder = !autoImport && !autoClose;
        this.bank = bank;
        this.pg = pg;
        this.daily = daily;
        this.mockPg = mockPg;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 한 서버에서만 다음 차례인 날짜와 단계를 실행하고 성공한 경우에만 완료로 기록합니다.
     */
    public <T> T run(LocalDate date, Step step, Supplier<T> action, Predicate<T> succeeded) {
        if (!checksOrder) {
            return locked(date, step.name(), action);
        }
        return locked(date, step.name(), () -> {
            DemoProgressResponse now = progress();
            if (now.startDate() == null) {
                throw new DemoRuleException("START_REQUIRED", "정산 시작일을 먼저 정해 주세요.");
            }
            if (now.completed().contains(new Completed(date, step.name()))) {
                throw new DemoRuleException("ALREADY_DONE", "이미 완료한 단계입니다.");
            }
            if (!now.nextDate().equals(date) || !now.nextStep().equals(step.name())) {
                throw new DemoRuleException("OUT_OF_ORDER", now.nextDate().getMonthValue() + "월 "
                    + now.nextDate().getDayOfMonth() + "일 " + Step.valueOf(now.nextStep()).label + "을 먼저 실행해 주세요.");
            }
            T result = action.get();
            if (succeeded.test(result)) {
                bank.update("""
                    INSERT INTO wooriduri_demo.progress (business_date, step, completed_at) VALUES (?, ?, UTC_TIMESTAMP(3))
                    """, date, step.name());
            }
            return result;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 저장된 완료 기록으로 다음에 실행할 날짜와 단계를 계산하고, 다른 담당자가 실행 중인 단계가 있으면 함께 돌려줍니다.
     */
    public DemoProgressResponse progress() {
        if (!checksOrder) {
            return new DemoProgressResponse(false, null, null, null, List.of(), null);
        }
        createTables();
        var running = running();
        var starts = bank.queryForList("SELECT start_date FROM wooriduri_demo.start_point", LocalDate.class);
        if (starts.isEmpty()) {
            return new DemoProgressResponse(true, null, null, null, List.of(), running);
        }
        var completed = bank.query("""
            SELECT business_date, step FROM wooriduri_demo.progress ORDER BY business_date, completed_at
            """, (rs, i) -> new Completed(rs.getObject(1, LocalDate.class), rs.getString(2)));
        LocalDate date = starts.getFirst();
        while (true) {
            for (Step step : Step.values()) {
                if (!completed.contains(new Completed(date, step.name()))) {
                    return new DemoProgressResponse(true, starts.getFirst(), date, step.name(), completed, running);
                }
            }
            date = date.plusDays(1);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 고른 업무일의 지급 처리 구간을 돌려줍니다. 날짜 버튼으로 진행 중이면 그날 ③ 정산 완료 뒤부터 ④ 지급 완료까지,
     *       자동 처리 중이면 한국 날짜 하루를 씁니다. 지난 날짜를 오늘 누르는 경우에도 그날 처리분만 묶기 위해서입니다.
     *       ③ 정산은 끝났고 ④ 지급이 아직 안 끝났으면 지금 시각까지를 구간으로 돌려줘, 지급 중 건수가 늘어나는 것을 볼 수 있게 합니다.
     */
    public DemoPayoutWindowResponse payoutWindow(LocalDate date) {
        if (!checksOrder) {
            var from = date.atStartOfDay(BUSINESS_ZONE).toInstant();
            return new DemoPayoutWindowResponse(date, "CALENDAR_DAY", from.toString(),
                date.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant().toString());
        }
        createTables();
        var times = bank.query("""
            SELECT step, completed_at FROM wooriduri_demo.progress
            WHERE business_date = ? AND step IN ('SETTLE', 'PAYOUT')
            """, (rs, i) -> java.util.Map.entry(rs.getString(1), rs.getObject(2, LocalDateTime.class)), date);
        var settle = times.stream().filter(t -> "SETTLE".equals(t.getKey())).map(java.util.Map.Entry::getValue).findFirst();
        var payout = times.stream().filter(t -> "PAYOUT".equals(t.getKey())).map(java.util.Map.Entry::getValue).findFirst();
        if (settle.isEmpty()) return new DemoPayoutWindowResponse(date, "NOT_RUN", null, null);
        if (payout.isEmpty()) {
            return new DemoPayoutWindowResponse(date, "RUNNING", settle.get().toInstant(ZoneOffset.UTC).toString(),
                java.time.Instant.now().toString());
        }
        return new DemoPayoutWindowResponse(date, "PAYOUT_RUN", settle.get().toInstant(ZoneOffset.UTC).toString(),
            payout.get().toInstant(ZoneOffset.UTC).toString());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 시작일 전에 밀린 결제를 마감하고 거래와 입금을 미리 수집한 뒤 시연 시작일을 저장합니다.
     */
    public DemoProgressResponse start(LocalDate date) {
        if (!checksOrder) {
            throw new DemoRuleException("DEMO_DISABLED", "자동 마감·수집이 켜져 있어 날짜별 정산을 시작할 수 없습니다.");
        }
        return locked(date, "START", () -> {
            if (!progress().completed().isEmpty()) {
                throw new DemoRuleException("ALREADY_STARTED", "이미 진행 중인 날짜별 정산이 있습니다.");
            }
            if (alreadyProcessed(date)) {
                throw new DemoRuleException("ALREADY_PROCESSED", "시작일 이후의 마감 또는 수집 데이터가 이미 있습니다.");
            }
            // 밀린 거래의 돈도 들어와 있어야 첫날부터 지급할 수 있다.
            int insufficient = mockPg.settleBefore(date).insufficient();
            var collected = daily.collect(date.atStartOfDay());
            if (insufficient > 0 || collected.steps().stream().anyMatch(step -> !"OK".equals(step.status()))) {
                throw new DemoRuleException("PREPARE_FAILED", "시작일 이전 데이터를 모두 수집하지 못했습니다. 다시 시도해 주세요.");
            }
            bank.update("REPLACE INTO wooriduri_demo.start_point (id, start_date, saved_at) VALUES (1, ?, UTC_TIMESTAMP(3))", date);
            return progress();
        });
    }

    private boolean alreadyProcessed(LocalDate date) {
        LocalDateTime utc = date.atStartOfDay(BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        return Boolean.TRUE.equals(bank.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM bank_interface_db.interface_platform_order WHERE ordered_at > ?)
                    OR EXISTS (SELECT 1 FROM bank_interface_db.interface_pg_payment WHERE approved_at > ?)
                """, Boolean.class, utc, utc))
            // 모의 PG 송금 전문 번호는 LAB-DAILY-REMIT-yyyyMMdd로 시작한다.
            || Boolean.TRUE.equals(pg.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pg_db.pg_outbox
                    WHERE message_id LIKE 'LAB-DAILY-REMIT-%' AND SUBSTRING(message_id, 17, 8) >= ?)
                """, Boolean.class, date.format(DateTimeFormatter.BASIC_ISO_DATE)));
    }

    private void createTables() {
        bank.execute("CREATE DATABASE IF NOT EXISTS wooriduri_demo");
        bank.execute("""
            CREATE TABLE IF NOT EXISTS wooriduri_demo.start_point (
                id TINYINT PRIMARY KEY, start_date DATE NOT NULL, saved_at DATETIME(3) NOT NULL)
            """);
        bank.execute("""
            CREATE TABLE IF NOT EXISTS wooriduri_demo.progress (
                business_date DATE NOT NULL, step VARCHAR(16) NOT NULL, completed_at DATETIME(3) NOT NULL,
                PRIMARY KEY (business_date, step))
            """);
        // 실행 중 표시. 잠금을 잡은 동안만 한 줄이 있고, 끝나면 지운다.
        bank.execute("""
            CREATE TABLE IF NOT EXISTS wooriduri_demo.running (
                id TINYINT PRIMARY KEY, business_date DATE NOT NULL, step VARCHAR(16) NOT NULL,
                started_at DATETIME(3) NOT NULL)
            """);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 지금 실행 중인 날짜와 단계를 돌려줍니다. 서버가 도중에 꺼져 기록만 남은 경우는 잠금이 풀려 있으므로 실행 중으로 보지 않습니다.
     */
    private DemoProgressResponse.Running running() {
        var rows = bank.query("""
            SELECT business_date, step, started_at FROM wooriduri_demo.running
            WHERE id = 1 AND IS_USED_LOCK('wooriduri_demo') IS NOT NULL
            """, (rs, i) -> new DemoProgressResponse.Running(rs.getObject(1, LocalDate.class), rs.getString(2),
                rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC)));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 서버가 두 대여도 날짜별 작업은 하나만 실행되도록 은행 DB의 이름 잠금을 잡고, 잠근 동안 다른 화면이 볼 수 있게 실행 중인 날짜와 단계를 기록합니다.
     */
    private <T> T locked(LocalDate date, String step, Supplier<T> action) {
        return bank.execute((ConnectionCallback<T>) connection -> {
            try (var statement = connection.createStatement()) {
                try (var result = statement.executeQuery("SELECT GET_LOCK('wooriduri_demo', 0)")) {
                    if (!result.next() || result.getInt(1) != 1) {
                        throw new ExternalJobBusyException("날짜별 정산");
                    }
                }
                try {
                    createTables();
                    bank.update("""
                        REPLACE INTO wooriduri_demo.running (id, business_date, step, started_at)
                        VALUES (1, ?, ?, UTC_TIMESTAMP(3))
                        """, date, step);
                    return action.get();
                } finally {
                    try {
                        bank.update("DELETE FROM wooriduri_demo.running WHERE id = 1");
                    } finally {
                        statement.execute("SELECT RELEASE_LOCK('wooriduri_demo')");
                    }
                }
            }
        });
    }
}
