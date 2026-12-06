/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 실제 MySQL에서 문제 유형별 건수(지급일 대기·환불 대기·완료 포함)와 구간별 지급·환불 처리 결과, 환불 완료 전체 합계가 원본 표의 현재 상태와 같고, 유형별 목록과 잘못된 요청 처리가 맞는지 읽기만 하여 검증합니다.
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
        assertEquals(java.util.List.of("PAID", "TRADE_MISMATCH", "ACCOUNT_INVALID",
            "CONTRACT_NOT_FOUND", "PARTICIPANT_INACTIVE", "SERVICE_NOT_COMPLETED",
            "PAYOUT_WAITING", "REFUND_REQUESTED", "REFUND_DONE"),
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
        // 환불 요청: 끝나지 않은 항공·의약품 환불 요청 수
        assertEquals(jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.settlement_refund rf
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
            WHERE rf.status NOT IN ('COMPLETED','REJECTED','BANK_RETURNED')
              AND (o.platform_id LIKE 'PLT-AIR-%' OR o.platform_id LIKE 'PLT-PHM-%')
            """, Long.class), counts.get("REFUND_REQUESTED"));
        var refunds = service.list("REFUND_REQUESTED", 0, 100);
        assertEquals(counts.get("REFUND_REQUESTED"), refunds.total());
        assertEquals(jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.settlement_refund rf
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
            WHERE rf.status IN ('COMPLETED','BANK_RETURNED')
              AND (o.platform_id LIKE 'PLT-AIR-%' OR o.platform_id LIKE 'PLT-PHM-%')
            """, Long.class), counts.get("REFUND_DONE"));
        refunds.items().forEach(row -> {
            assertNotNull(row.platformName());
            assertTrue(row.reason().contains("이용"), row.reason());
        });
    }

    @Test void refundTotalMatchesCompletedRefunds() {
        var total = service.refundTotal();
        var source = jdbc.queryForMap("""
            SELECT COUNT(*) cnt, COALESCE(SUM(rf.amount), 0) amount FROM bank_settlement_db.settlement_refund rf
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
            WHERE rf.status IN ('COMPLETED','BANK_RETURNED')
              AND (o.platform_id LIKE 'PLT-AIR-%' OR o.platform_id LIKE 'PLT-PHM-%')
            """);
        assertEquals(((Number) source.get("cnt")).longValue(), total.count());
        assertEquals(((java.math.BigDecimal) source.get("amount")).toPlainString(), total.amount());
        assertEquals(service.summary().types().stream().filter(t -> t.type().equals("REFUND_DONE"))
            .findFirst().orElseThrow().count(), total.count());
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

    /** 구간을 주면 정상 지급·환불 완료가 그 구간에 끝난 건만 나오고, 일별 합계와 목록 건수가 같다. */
    @Test void windowLimitsPaidAndRefundToProcessedTime() {
        String from = "2026-12-05T16:16:17.309Z", to = "2026-12-05T16:40:27.287Z";
        var processed = service.processed(from, to);
        assertEquals(processed.paidCount(), service.list("PAID", 0, 1, from, to).total());
        assertEquals(processed.refundCount(), service.list("REFUND_DONE", 0, 1, from, to).total());
        assertEquals(jdbc.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.settlement_payout_instruction pi
            JOIN bank_core_db.core_transfer t ON t.payout_id = pi.payout_id AND t.status = 'SUCCEEDED'
            WHERE pi.recipient_type = 'MERCHANT' AND pi.status = 'PAID'
              AND t.completed_at > '2026-12-05 16:16:17.309' AND t.completed_at <= '2026-12-05 16:40:27.287'
            """, Long.class), processed.paidCount());
        // 전체 기간 건수는 구간 건수보다 작을 수 없다.
        assertTrue(service.list("PAID", 0, 1).total() >= processed.paidCount());
        // 구간 없이 처리 결과를 부르거나 순서가 틀리면 400
        assertThrows(ResponseStatusException.class, () -> service.processed(null, to));
        assertThrows(ResponseStatusException.class, () -> service.processed(to, from));
        assertThrows(ResponseStatusException.class, () -> service.list("PAID", 0, 1, from, null));
    }
}
