/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 격리된 7-2 목데이터로 모의 PG 마감의 묶음 저장이 누적 잔액과 중복 방지를 지키고 SQL 횟수를 줄이는지 검증합니다.
 */
package com.woori.wooriduri.external;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.woori.wooriduri.external.service.MockPgSettlementService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "WOORIDURI_PG_CLOSE_ISOLATED_DB", matches = "true")
class MockPgSettlementBatchIntegrationTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 4);
    @Autowired @Qualifier("pgJdbcTemplate") JdbcTemplate pg;
    @Autowired MockPgSettlementService service;

    @Test
    void closesLargeDayInChunksWithRunningBalance() {
        // 한 가맹점의 결제가 묶음 크기(250)를 여러 번 넘도록 하루치 결제를 늘린다.
        pg.update("""
            INSERT INTO pg_db.pg_transaction
                (merchant_key, pg_id, payment_id, order_ref, amount_krw, status, approved_at, source_revision, merchant_ref)
            SELECT t.merchant_key, t.pg_id, CONCAT(t.payment_id, '-', n.n), CONCAT('B', n.n, '-', t.transaction_id),
                   t.amount_krw, t.status, t.approved_at, t.source_revision, t.merchant_ref
            FROM pg_db.pg_transaction t
            JOIN (WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 60) SELECT n FROM seq) n
            WHERE t.approved_at >= '2026-12-03 15:00:00' AND t.approved_at < '2026-12-04 15:00:00'
              AND t.status = 'APPROVED' AND t.batch_id IS NULL
              AND t.cancel_requested_at IS NULL AND t.platform_cancel_request_id IS NULL
            """);
        BigDecimal before = balances();
        long questions = questions();

        var result = service.settle(DAY);

        long used = questions() - questions;
        System.out.println("결제 " + result.payments() + "건 마감에 사용한 PG DB 명령 수: " + used);
        assertTrue(result.payments() > 10_000);
        assertTrue(used < result.payments() / 10, "PG DB 명령 수: " + used);
        assertEquals(0, result.insufficient());
        // 받은 만큼 그대로 송금하므로 마감 전후 잔액이 같다.
        assertEquals(before, balances());
        // 저장 순서대로 잔액이 거래 금액만큼만 늘거나 줄어야 한다.
        assertEquals(0, pg.queryForObject("""
            SELECT COUNT(*) FROM (
                SELECT balance_after, amount, transaction_type,
                       LAG(balance_after) OVER (PARTITION BY account_id, batch_id ORDER BY transaction_id) AS previous
                FROM pg_db.pg_fund_transaction WHERE batch_id LIKE 'PGB-20261204-%') f
            WHERE previous IS NOT NULL
              AND balance_after <> previous + IF(transaction_type = 'PAYMENT_CAPTURED', amount, -amount)
            """, Long.class));
        assertEquals(result.payments(), pg.queryForObject("""
            SELECT COUNT(*) FROM pg_db.pg_transaction WHERE batch_id LIKE 'PGB-20261204-%'
            """, Integer.class));

        // 같은 날짜를 다시 마감해도 새 배치를 만들지 않는다.
        assertEquals(0, service.settle(DAY).batches());
    }

    private BigDecimal balances() {
        return pg.queryForObject("SELECT SUM(balance) FROM pg_db.pg_funding_account", BigDecimal.class);
    }

    private long questions() {
        return Long.parseLong(pg.queryForMap("SHOW GLOBAL STATUS LIKE 'Questions'").get("Value").toString());
    }
}
