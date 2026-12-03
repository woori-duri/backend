/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 격리된 7-2 목데이터로 거래 묶음 저장과 날짜별 수집이 누락·중복 없이 필요한 거래만 처리하는지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.time.LocalDateTime;

import com.woori.wooriduri.external.service.ExternalTradeImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "WOORIDURI_TRADE_ISOLATED_DB", matches = "true")
class ExternalTradeBatchImportIntegrationTest {
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired @Qualifier("platformJdbcTemplate") JdbcTemplate platform;
    @Autowired @Qualifier("pgJdbcTemplate") JdbcTemplate pg;
    @Autowired ExternalTradeImportService trades;

    /** 격리된 임시 DB에서만 실행한다. 두 테스트가 서로의 수집 결과에 영향받지 않게 비운다. */
    @BeforeEach
    void clearCollectedTrades() {
        bank.update("DELETE FROM bank_interface_db.interface_platform_order");
        bank.update("DELETE FROM bank_interface_db.interface_pg_payment");
        bank.update("DELETE FROM bank_interface_db.interface_message WHERE message_type IN ('PLATFORM_ORDER', 'PG_PAYMENT')");
    }

    @Test
    void savesInBatchesWithoutLosingOrDuplicatingTrades() {
        long orders = platform.queryForObject("""
            SELECT COUNT(*) FROM platform_db.platform_trade WHERE status IN ('PAID', 'COMPLETED', 'CANCELED')
            """, Long.class);
        long payments = pg.queryForObject("SELECT COUNT(*) FROM pg_db.pg_transaction", Long.class);
        long before = questions();

        var first = trades.collect();

        long used = questions() - before;
        assertEquals(orders, first.orders());
        assertEquals(payments, first.payments());
        assertEquals(orders, count("interface_platform_order"));
        assertEquals(payments, count("interface_pg_payment"));
        assertEquals(0, bank.queryForObject("""
            SELECT COUNT(*) FROM bank_interface_db.interface_message
            WHERE message_type IN ('PLATFORM_ORDER', 'PG_PAYMENT') AND status <> 'APPLIED'
            """, Long.class));
        // 한 건씩 저장하면 거래 수의 몇 배가 된다. 묶음이면 거래 수보다 훨씬 적다.
        System.out.println("거래 " + (orders + payments) + "건 저장에 사용한 은행 DB 명령 수: " + used);
        assertTrue(used < (orders + payments) / 10, "은행 DB 명령 수: " + used);

        // 같은 데이터를 다시 수집해도 새로 반영하지 않는다.
        var again = trades.collect();
        assertEquals(0, again.orders() + again.payments());
        assertEquals(orders, count("interface_platform_order"));

        // 수정 차수가 올라간 주문 한 건만 갱신한다.
        long changed = platform.queryForObject("""
            SELECT MIN(trade_id) FROM platform_db.platform_trade WHERE status = 'PAID' AND hold_status = 'CLEAR'
            """, Long.class);
        platform.update("""
            UPDATE platform_db.platform_trade SET hold_status = 'HELD', source_revision = source_revision + 1
            WHERE trade_id = ?
            """, changed);
        assertEquals(1, trades.recheckOpenOrders());
        assertEquals("HELD", bank.queryForObject("""
            SELECT o.hold_status FROM bank_interface_db.interface_platform_order o
            JOIN bank_interface_db.interface_message m ON m.message_id = o.source_message_id
            WHERE m.external_id LIKE CONCAT(?, ':%')
            """, String.class, changed));

        // 묶음 중간의 한 건이 잘못되어도 그 앞의 정상 거래는 저장하고 오류는 그대로 알린다.
        bank.update("DELETE FROM bank_interface_db.interface_pg_payment");
        bank.update("DELETE FROM bank_interface_db.interface_message WHERE message_type = 'PG_PAYMENT'");
        String reference = pg.queryForObject("""
            SELECT CONCAT(transaction_id, ':', source_revision) FROM pg_db.pg_transaction
            ORDER BY transaction_id LIMIT 1 OFFSET 10
            """, String.class);
        String pgId = pg.queryForObject("""
            SELECT pg_id FROM pg_db.pg_transaction ORDER BY transaction_id LIMIT 1 OFFSET 10
            """, String.class);
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', 'PG', ?, 'PG_PAYMENT', ?, '{}', REPEAT('0', 64), 'RECEIVED', UTC_TIMESTAMP(3))
            """, pgId, reference);
        assertThrows(IllegalStateException.class, () -> trades.collect());
        assertEquals(10, count("interface_pg_payment"));
    }

    @Test
    void collectsOnlyTheSelectedDayEvenWhenSourceIdsAreNotInDateOrder() {
        // 한국 시간 12월 1일 00:00까지의 이전 데이터를 먼저 수집한 뒤 하루씩 수집한다.
        LocalDateTime until = LocalDateTime.of(2026, 11, 30, 15, 0);
        long orderPosition = trades.collectNewOrders(0, until).next();
        long paymentPosition = trades.collectNewPayments(0, until).next();
        for (int day = 1; day <= 8; day++) {
            LocalDateTime from = until;
            until = until.plusDays(1);
            long before = questions();
            var orders = trades.collectNewOrders(orderPosition, until);
            var payments = trades.collectNewPayments(paymentPosition, until);
            long used = questions() - before;

            assertEquals(platform.queryForObject("""
                SELECT COUNT(*) FROM platform_db.platform_trade
                WHERE created_at > ? AND created_at <= ? AND status IN ('PAID', 'COMPLETED', 'CANCELED')
                """, Long.class, from, until), orders.applied());
            assertEquals(pg.queryForObject("""
                SELECT COUNT(*) FROM pg_db.pg_transaction WHERE approved_at > ? AND approved_at <= ?
                """, Long.class, from, until), payments.applied());
            System.out.println("12월 " + day + "일 주문 " + orders.applied() + ", 결제 " + payments.applied()
                + ", 은행 DB 명령 수 " + used);
            // 하루 수백 건이면 묶음 몇 번으로 끝난다. 이전 날짜를 다시 저장하면 이 값을 넘는다.
            assertTrue(used < 60, "은행 DB 명령 수: " + used);
            orderPosition = orders.next();
            paymentPosition = payments.next();
        }
        // 같은 날짜를 다시 눌러도 새로 반영하지 않는다.
        assertEquals(0, trades.collectNewOrders(orderPosition, until).applied());
    }

    private long count(String table) {
        return bank.queryForObject("SELECT COUNT(*) FROM bank_interface_db." + table, Long.class);
    }

    private long questions() {
        return Long.parseLong(bank.queryForMap("SHOW GLOBAL STATUS LIKE 'Questions'").get("Value").toString());
    }
}
