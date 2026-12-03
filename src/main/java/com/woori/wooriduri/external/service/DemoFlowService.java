/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 시연 버튼을 날짜와 단계 순서대로만 실행하게 하고 진행 상태, 시작 상태 저장과 초기화를 관리합니다.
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

import com.woori.wooriduri.external.dto.DemoProgressResponse;
import com.woori.wooriduri.external.dto.DemoProgressResponse.Completed;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * app.demo.enabled=true인 서버에서만 순서를 검사하고 초기화를 허용한다. 꺼져 있으면 버튼 API는 기존처럼 동작한다.
 * 진행 기록은 팀 스키마가 아닌 은행 DB의 wooriduri_demo 스키마에 둔다.
 */
@Service
public class DemoFlowService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");

    /** 한 날짜에서 눌러야 하는 버튼 순서. 정산과 지급 API가 생기면 뒤에 추가한다. */
    public enum Step {
        PG_CLOSE("마감"), COLLECT("수집");

        private final String label;

        Step(String label) {
            this.label = label;
        }
    }

    private final boolean enabled;
    private final JdbcTemplate bank;
    private final JdbcTemplate pg;
    private final ExternalDailyImportService daily;
    private final DemoSnapshotService snapshots;

    public DemoFlowService(@Value("${app.demo.enabled:false}") boolean enabled,
            @Value("${app.external.auto-import.enabled:false}") boolean autoImport,
            @Value("${app.external.mock-pg-settlement.scheduled:false}") boolean autoClose,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank, @Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            ExternalDailyImportService daily, DemoSnapshotService snapshots) {
        if (enabled && (autoImport || autoClose)) {
            // 자동 실행이 켜져 있으면 서버 기동 때 지난 날짜가 한꺼번에 처리되어 날짜별 시연을 할 수 없다.
            throw new IllegalStateException("시연 모드에서는 자동 수집과 모의 PG 자동 마감 옵션을 꺼야 합니다.");
        }
        this.enabled = enabled;
        this.bank = bank;
        this.pg = pg;
        this.daily = daily;
        this.snapshots = snapshots;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 다음 차례인 날짜와 단계만 실행하고 성공한 경우에만 완료로 기록합니다.
     */
    public <T> T run(LocalDate date, Step step, Supplier<T> action, Predicate<T> succeeded) {
        if (!enabled) {
            return action.get();
        }
        return locked(() -> {
            DemoProgressResponse now = progress();
            if (now.startDate() == null) {
                throw new DemoRuleException("START_POINT_REQUIRED", "시연 시작 상태를 먼저 저장해 주세요.");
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
     * 날짜: 2026-12-03
     * 기능: 저장된 완료 기록으로 다음에 실행할 날짜와 단계를 계산합니다.
     */
    public DemoProgressResponse progress() {
        if (!enabled) {
            return new DemoProgressResponse(false, null, null, null, List.of());
        }
        createTables();
        var starts = bank.queryForList("SELECT start_date FROM wooriduri_demo.start_point", LocalDate.class);
        if (starts.isEmpty()) {
            return new DemoProgressResponse(true, null, null, null, List.of());
        }
        var completed = bank.query("""
            SELECT business_date, step FROM wooriduri_demo.progress ORDER BY business_date, completed_at
            """, (rs, i) -> new Completed(rs.getObject(1, LocalDate.class), rs.getString(2)));
        LocalDate date = starts.getFirst();
        while (true) {
            for (Step step : Step.values()) {
                if (!completed.contains(new Completed(date, step.name()))) {
                    return new DemoProgressResponse(true, starts.getFirst(), date, step.name(), completed);
                }
            }
            date = date.plusDays(1);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 시작일 이전 거래를 미리 수집한 뒤 전체 데이터를 초기화 기준으로 저장합니다.
     */
    public DemoProgressResponse saveStart(LocalDate date) {
        requireEnabled();
        return locked(() -> {
            if (!progress().completed().isEmpty()) {
                throw new DemoRuleException("RESET_REQUIRED", "진행 중인 시연이 있습니다. 먼저 초기화해 주세요.");
            }
            if (alreadyProcessed(date)) {
                throw new DemoRuleException("ALREADY_PROCESSED", "시작일 이후의 마감 또는 수집 데이터가 이미 있어 시작 상태로 저장할 수 없습니다.");
            }
            // 저장 도중 실패한 복사본으로 초기화하지 않도록 기록을 먼저 지우고 마지막에 남긴다.
            bank.update("DELETE FROM wooriduri_demo.start_point");
            var collected = daily.collect(date.atStartOfDay());
            if (collected.steps().stream().anyMatch(step -> !"OK".equals(step.status()))) {
                throw new DemoRuleException("PREPARE_FAILED", "시작일 이전 데이터를 모두 수집하지 못했습니다. 다시 시도해 주세요.");
            }
            snapshots.save();
            bank.update("INSERT INTO wooriduri_demo.start_point (id, start_date, saved_at) VALUES (1, ?, UTC_TIMESTAMP(3))", date);
            return progress();
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 저장한 시작 상태로 모든 데이터를 되돌리고 진행 기록을 비웁니다.
     */
    public DemoProgressResponse reset() {
        requireEnabled();
        return locked(() -> {
            if (progress().startDate() == null) {
                throw new DemoRuleException("START_POINT_REQUIRED", "저장된 시연 시작 상태가 없습니다.");
            }
            snapshots.restore();
            bank.update("DELETE FROM wooriduri_demo.progress");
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

    private void requireEnabled() {
        if (!enabled) {
            throw new DemoRuleException("DEMO_DISABLED", "시연 모드가 꺼져 있습니다.");
        }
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
    }

    /** 서버가 두 대여도 시연 작업은 하나만 실행되도록 은행 DB의 이름 잠금을 쓴다. 연결이 끊기면 자동으로 풀린다. */
    private <T> T locked(Supplier<T> action) {
        return bank.execute((ConnectionCallback<T>) connection -> {
            try (var statement = connection.createStatement()) {
                try (var result = statement.executeQuery("SELECT GET_LOCK('wooriduri_demo', 0)")) {
                    if (!result.next() || result.getInt(1) != 1) {
                        throw new ExternalJobBusyException("시연");
                    }
                }
                try {
                    return action.get();
                } finally {
                    statement.execute("SELECT RELEASE_LOCK('wooriduri_demo')");
                }
            }
        });
    }
}
