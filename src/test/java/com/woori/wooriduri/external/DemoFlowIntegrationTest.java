/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 격리된 7-2 목데이터로 시연 버튼의 날짜 순서 검사와 초기화 뒤 데이터가 시작 상태와 같은지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.woori.wooriduri.external.controller.DemoCloseController;
import com.woori.wooriduri.external.dto.DemoStartRequest;
import com.woori.wooriduri.external.dto.ExternalCollectRequest;
import com.woori.wooriduri.external.dto.PgCloseRequest;
import com.woori.wooriduri.external.service.DemoRuleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "app.demo.enabled=true")
@EnabledIfEnvironmentVariable(named = "WOORIDURI_DEMO_ISOLATED_DB", matches = "true")
class DemoFlowIntegrationTest {
    private static final LocalDate FIRST = LocalDate.of(2026, 12, 1);
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired @Qualifier("pgJdbcTemplate") JdbcTemplate pg;
    @Autowired @Qualifier("platformJdbcTemplate") JdbcTemplate platform;
    @Autowired DemoCloseController demo;

    @Test
    void runsDaysInOrderAndResetsToStart() {
        rejected("START_POINT_REQUIRED", () -> close(FIRST));
        rejected("START_POINT_REQUIRED", () -> demo.reset());
        demo.saveStart(new DemoStartRequest(FIRST));
        var start = checksums();

        // 순서가 다른 버튼은 데이터를 바꾸지 않고 거절한다.
        rejected("OUT_OF_ORDER", () -> collect(FIRST));
        rejected("OUT_OF_ORDER", () -> close(FIRST.plusDays(1)));
        assertEquals(start, checksums());

        List<Integer> firstRun = runAllDays();
        assertNotEquals(start, checksums());
        rejected("ALREADY_DONE", () -> close(FIRST));
        rejected("RESET_REQUIRED", () -> demo.saveStart(new DemoStartRequest(FIRST)));

        var reset = demo.reset();
        assertEquals(FIRST, reset.nextDate());
        assertEquals("PG_CLOSE", reset.nextStep());
        assertEquals(start, checksums());
        // 초기화 뒤 다시 1일부터 실행해도 결과가 같아야 한다.
        assertEquals(firstRun, runAllDays());
    }

    private List<Integer> runAllDays() {
        var results = new java.util.ArrayList<Integer>();
        for (int i = 0; i < 8; i++) {
            LocalDate day = FIRST.plusDays(i);
            results.add(close(day).payments());
            collect(day);
            assertEquals(day.plusDays(1), demo.progress().nextDate());
        }
        results.add(bank.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit", Integer.class));
        return results;
    }

    private com.woori.wooriduri.external.dto.PgCloseResponse close(LocalDate day) {
        return demo.closePg(new PgCloseRequest(day));
    }

    private void collect(LocalDate day) {
        demo.collect(new ExternalCollectRequest(day.plusDays(1).atStartOfDay()));
    }

    private static void rejected(String code, org.junit.jupiter.api.function.Executable action) {
        assertEquals(code, assertThrows(DemoRuleException.class, action).code());
    }

    private Map<String, Object> checksums() {
        var result = new TreeMap<String, Object>();
        for (JdbcTemplate jdbc : List.of(bank, pg, platform)) {
            for (String table : jdbc.queryForList("""
                    SELECT CONCAT(table_schema, '.', table_name) FROM information_schema.tables
                    WHERE table_schema IN ('bank_core_db', 'bank_interface_db', 'bank_settlement_db', 'bank_analytics_db',
                        'pg_db', 'platform_db') AND table_type = 'BASE TABLE'
                    """, String.class)) {
                result.put(table, jdbc.queryForMap("CHECKSUM TABLE " + table).get("Checksum"));
            }
        }
        return result;
    }
}
