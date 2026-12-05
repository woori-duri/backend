/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 실제 MySQL에서 정산 요청 상태가 항목 상태로 계산되는지(완료=모든 항목 끝남, 보류=진행할 항목 없음), 상태 조건 조회와 보류 사유 요약이 맞는지 읽기만 하여 검증합니다.
 */
package com.woori.wooriduri.settlement;

import static org.junit.jupiter.api.Assertions.*;

import com.woori.wooriduri.settlement.service.SettlementOperationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SettlementRequestStatusTest {
    private static final String ITEMS = """
        SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items i
        LEFT JOIN bank_settlement_db.settlement_payout_instruction payout
          ON payout.seller_settlement_item_id = i.seller_settlement_item_id AND payout.recipient_type = 'MERCHANT'
        LEFT JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id = i.seller_settlement_item_id
        WHERE i.request_id = ?
        """;
    private static final String NOT_DONE = """
         AND NOT (payout.status <=> 'PAID' OR i.eligibility_status = 'EXCLUDED' OR i.approval_status = 'CANCELED')""";
    private static final String NOT_STUCK = """
         AND NOT (i.approval_status = 'HELD' OR i.eligibility_status = 'HELD'
              OR (i.calculation_status = 'BLOCKED' AND i.eligibility_status <> 'WAITING_USAGE')
              OR pc.payout_status <=> 'HELD')""";

    @Autowired SettlementOperationService service;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;

    @Test void statusFollowsItemStates() {
        var page = service.requests(null, null, null, null, 0, 100);
        for (var row : page.items()) {
            long id = Long.parseLong(row.requestId());
            long items = jdbc.queryForObject(ITEMS, Long.class, id);
            if (items == 0) continue;
            long open = jdbc.queryForObject(ITEMS + NOT_DONE, Long.class, id);
            long moving = jdbc.queryForObject(ITEMS + NOT_DONE + NOT_STUCK, Long.class, id);
            String expected = open == 0 ? "COMPLETED" : moving == 0 ? "HELD" : "PROCESSING";
            assertEquals(expected, row.status(), "요청 " + id);
        }
    }

    @Test void statusFilterUsesComputedStatus() {
        for (String status : new String[]{"COMPLETED", "HELD", "PROCESSING"}) {
            var filtered = service.requests(null, status, null, null, 0, 100);
            assertTrue(filtered.items().stream().allMatch(row -> status.equals(row.status())), status);
        }
    }

    @Test void heldRequestsExplainWhy() {
        var held = service.requests(null, "HELD", null, null, 0, 100);
        assertTrue(held.items().stream().allMatch(row -> row.holdReasons() != null && row.holdReasons().endsWith("건")));
        var all = service.requests(null, null, null, null, 0, 100);
        for (var row : all.items()) {
            if (row.holdReasons() == null) continue;
            long sum = java.util.Arrays.stream(row.holdReasons().split(", "))
                .mapToLong(part -> Long.parseLong(part.substring(part.lastIndexOf(' ') + 1, part.length() - 1))).sum();
            // 사유 건수 합 = 끝나지 않았고 사람이 확인해야 하는 항목 수
            long stuck = jdbc.queryForObject(ITEMS + NOT_DONE + " AND NOT (1=1 " + NOT_STUCK + ")",
                Long.class, Long.parseLong(row.requestId()));
            assertEquals(stuck, sum, "요청 " + row.requestId());
            assertEquals(stuck, row.heldCount(), "보류 건수 " + row.requestId());
        }
    }
}
