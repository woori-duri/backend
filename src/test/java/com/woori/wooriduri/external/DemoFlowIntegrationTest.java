/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 격리된 7-2 목데이터로 시연 버튼이 날짜 순서대로만 실행되고 거절된 요청은 데이터를 바꾸지 않으며 날짜별 입금·지급·환불이 날짜에 맞게 끝까지 처리되는지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.woori.wooriduri.external.controller.DemoCloseController;
import com.woori.wooriduri.external.dto.DemoDayRequest;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "app.demo.enabled=true")
@EnabledIfEnvironmentVariable(named = "WOORIDURI_DEMO_ISOLATED_DB", matches = "true")
class DemoFlowIntegrationTest {
    private static final LocalDate FIRST = LocalDate.of(2026, 12, 1);
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired @Qualifier("pgJdbcTemplate") JdbcTemplate pg;
    @Autowired @Qualifier("platformJdbcTemplate") JdbcTemplate platform;
    @Autowired DemoCloseController demo;

    @Test
    void runsDaysOnlyInOrder() {
        rejected("START_REQUIRED", () -> close(FIRST));
        demo.start(new DemoStartRequest(FIRST));
        var start = checksums();

        // 순서가 다른 버튼은 데이터를 바꾸지 않고 거절한다.
        rejected("OUT_OF_ORDER", () -> collect(FIRST));
        rejected("OUT_OF_ORDER", () -> close(FIRST.plusDays(1)));
        assertEquals(start, checksums());

        for (int i = 0; i < 8; i++) {
            LocalDate day = FIRST.plusDays(i);
            assertTrue(close(day).payments() > 0);
            BigDecimal before = deposited();
            collect(day);
            assertEquals(deposited().subtract(before), new BigDecimal(demo.deposits(day).amount()));
            rejected("OUT_OF_ORDER", () -> demo.payout(new DemoDayRequest(day)));
            settleAndPay(day);
            // 시작일 전에 밀린 정산이 있어 첫날부터 지급한다.
            assertTrue(paid().signum() > 0);
            assertEquals(day.plusDays(1), demo.progress().nextDate());
            // 그날까지 요청된 취소만 들어온다.
            assertEquals(platform.queryForObject("""
                SELECT COUNT(*) FROM platform_db.platform_trade
                WHERE cancel_status = 'REQUESTED' AND cancel_requested_at <= ?
                """, Integer.class, day.plusDays(1).atStartOfDay().minusHours(9)), refunds(null));
        }

        // 거절된 취소는 정상 결제이므로 모두 송금한다.
        var rejectedCancels = platform.queryForList("""
            SELECT pg_payment_id FROM platform_db.platform_trade WHERE cancel_status = 'REJECTED'
            """, String.class);
        assertTrue(!rejectedCancels.isEmpty());
        assertEquals(0, pg.queryForObject("SELECT COUNT(*) FROM pg_db.pg_transaction WHERE batch_id IS NULL AND payment_id IN ("
            + String.join(", ", java.util.Collections.nCopies(rejectedCancels.size(), "?")) + ")",
            Integer.class, rejectedCancels.toArray()));

        // 정산계가 승인하기 전에는 환불이 끝나지 않고, 승인하면 다음 수집에서 끝난다.
        int requested = refunds(null);
        assertEquals(requested, refunds("REQUESTED"));
        bank.update("UPDATE bank_settlement_db.settlement_refund SET status = 'APPROVED'");
        close(FIRST.plusDays(8));
        collect(FIRST.plusDays(8));
        assertEquals(requested, refunds("COMPLETED"));
        rejected("ALREADY_DONE", () -> close(FIRST));
        rejected("ALREADY_STARTED", () -> demo.start(new DemoStartRequest(FIRST)));
    }

    private void settleAndPay(LocalDate day) {
        BigDecimal before = paid();
        var settled = demo.settle(new DemoDayRequest(day));
        assertEquals(before, paid());
        var payout = demo.payout(new DemoDayRequest(day));
        assertEquals(paid().subtract(before), new BigDecimal(payout.amount()));
        // 고른 날짜보다 늦게 지급할 돈은 나가지 않는다.
        assertEquals(0, bank.queryForObject("""
            SELECT COUNT(*) FROM bank_core_db.core_transfer t
            JOIN bank_settlement_db.settlement_payout_instruction i ON i.payout_id = t.payout_id
            JOIN bank_settlement_db.seller_settlement_items s ON s.seller_settlement_item_id = i.seller_settlement_item_id
            WHERE s.scheduled_payout_date > ?
            """, Integer.class, day));
        System.out.println("DEMO " + settled + " " + payout);
    }

    private BigDecimal paid() {
        return bank.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM bank_core_db.core_transfer", BigDecimal.class);
    }

    private Integer refunds(String status) {
        return bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_refund WHERE ? IS NULL OR status = ?",
            Integer.class, status, status);
    }

    private BigDecimal deposited() {
        return bank.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM bank_core_db.core_deposit", BigDecimal.class);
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
