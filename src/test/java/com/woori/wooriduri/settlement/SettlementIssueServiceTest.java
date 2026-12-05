/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 실제 MySQL에서 문제 유형별 건수(지급일 대기 포함)가 원본 표의 현재 상태와 같고, 유형별 목록과 잘못된 요청 처리가 맞는지 읽기만 하여 검증합니다.
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.dto.SettlementIssueSummaryResponse;
import com.woori.wooriduri.settlement.service.SettlementIssueService;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SettlementIssueServiceTest {
    @Autowired SettlementIssueService service;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;

    @Test void countsMatchSourceTables() {
        var counts = service.summary().types().stream()
            .collect(Collectors.toMap(SettlementIssueSummaryResponse.TypeCount::type,
                SettlementIssueSummaryResponse.TypeCount::count));
        assertEquals(java.util.List.of("PAID", "TRADE_MISMATCH", "FUND_INSUFFICIENT", "ACCOUNT_INVALID",
            "CONTRACT_NOT_FOUND", "PARTICIPANT_INACTIVE", "SERVICE_NOT_COMPLETED",
            "PAYOUT_WAITING"),
            service.summary().types().stream().map(SettlementIssueSummaryResponse.TypeCount::type).toList());
        assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.trade_reconciliations "
            + "WHERE trade_status='MISMATCHED'", Long.class), counts.get("TRADE_MISMATCH"));
        assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.payout_checks "
            + "WHERE seller_check_status='INVALID'", Long.class), counts.get("ACCOUNT_INVALID"));
        assertTrue(counts.get("SERVICE_NOT_COMPLETED") >= jdbc.queryForObject("SELECT COUNT(*) FROM "
            + "bank_settlement_db.seller_settlement_items WHERE eligibility_status='WAITING_USAGE'", Long.class));
        assertEquals(jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.payout_checks pc
            WHERE pc.payout_status='WAITING' AND JSON_CONTAINS(pc.reason_codes, '"PAYOUT_NOT_DUE"')
              AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                  WHERE pi.seller_settlement_item_id=pc.seller_settlement_item_id
                    AND pi.recipient_type='MERCHANT' AND pi.status='PAID')
            """, Long.class), counts.get("PAYOUT_WAITING"));
    }

    @Test void listsRowsOfTheChosenTypeWithTotal() {
        var page = service.list("ACCOUNT_INVALID", 0, 5);
        assertEquals(service.summary().types().stream().filter(t -> t.type().equals("ACCOUNT_INVALID"))
            .findFirst().orElseThrow().count(), page.total());
        assertTrue(page.items().size() <= 5);
        page.items().forEach(row -> assertTrue(row.reference().startsWith("항목 ")));
    }

    @Test void rejectsUnknownTypeAndBadPage() {
        assertThrows(ResponseStatusException.class, () -> service.list("DROP TABLE", 0, 20));
        assertThrows(ResponseStatusException.class, () -> service.list("PAID", 0, 101));
        assertThrows(ResponseStatusException.class, () -> service.list("PAID", -1, 20));
    }
}
