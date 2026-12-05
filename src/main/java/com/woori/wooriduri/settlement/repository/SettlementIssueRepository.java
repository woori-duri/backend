/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 은행 정산 DB에서 지급 점검·거래 대사·정산 항목 상태를 읽어 문제 유형별 건수와 해당 건 목록을 조회합니다.
 *       이용 전 대기와, 이용 완료 후 정산 주기만큼 기다리는 지급일 대기를 구분합니다.
 */
package com.woori.wooriduri.settlement.repository;

import com.woori.wooriduri.settlement.dto.SettlementIssueListResponse;
import com.woori.wooriduri.settlement.dto.SettlementIssueSummaryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementIssueRepository {
    /** 판매자 정산 항목 기준 유형: 화면 이름과 현재 상태 조건. 잔액 부족은 중복으로 제외된 옛 점검을 빼 지금 막힌 건만 셉니다. */
    private static final String PAID = """
        EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                WHERE pi.seller_settlement_item_id = i.seller_settlement_item_id
                  AND pi.recipient_type = 'MERCHANT' AND pi.status = 'PAID')""";
    /** 유형별 [화면 이름, 현재 상태 조건, (선택) 사유 문구 SQL]. */
    private static final Map<String, String[]> ITEM_TYPES = new LinkedHashMap<>();
    static {
        ITEM_TYPES.put("PAID", new String[]{"정상 지급", PAID});
        ITEM_TYPES.put("FUND_INSUFFICIENT", new String[]{"잔액 부족",
            "pc.fund_check_status = 'INSUFFICIENT' AND pc.payout_status <> 'EXCLUDED'"});
        ITEM_TYPES.put("ACCOUNT_INVALID", new String[]{"계좌 오류", "pc.seller_check_status = 'INVALID'"});
        ITEM_TYPES.put("CONTRACT_NOT_FOUND", new String[]{"승인 계약 미확인",
            "i.eligibility_status = 'HELD' AND i.eligibility_reason LIKE 'APPROVED_CONTRACT_NOT_FOUND%'"});
        ITEM_TYPES.put("PARTICIPANT_INACTIVE", new String[]{"거래 정지 업체",
            "i.eligibility_status = 'HELD' AND i.eligibility_reason LIKE 'PARTICIPANT_NOT_ACTIVE%'"});
        ITEM_TYPES.put("SERVICE_NOT_COMPLETED", new String[]{"서비스 미완료", """
            (i.eligibility_status = 'WAITING_USAGE'
             OR (pc.payout_status = 'WAITING' AND JSON_CONTAINS(pc.reason_codes, '"SERVICE_NOT_COMPLETED"')
                 AND NOT""" + " " + PAID + "))"});
        ITEM_TYPES.put("PAYOUT_WAITING", new String[]{"지급일 대기", """
            pc.payout_status = 'WAITING' AND JSON_CONTAINS(pc.reason_codes, '"PAYOUT_NOT_DUE"')
            AND NOT""" + " " + PAID, """
            CONCAT('이용 완료 ', DATE_FORMAT(DATE_ADD(o.service_completed_at, INTERVAL 9 HOUR), '%m-%d'),
                   ' · 지급 예정일 전 대기')"""});
    }
    public static final String TRADE_MISMATCH = "TRADE_MISMATCH";

    private static final String ITEM_FROM = """
        FROM bank_settlement_db.seller_settlement_items i
        JOIN bank_settlement_db.settlement_request r ON r.request_id = i.request_id
        JOIN bank_settlement_db.platform p ON p.platform_id = r.platform_id
        LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id = i.merchant_id
        JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = i.trade_reconciliation_id
        JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
        LEFT JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id = i.seller_settlement_item_id
        """;

    private final JdbcTemplate bank;

    public SettlementIssueRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public static boolean supports(String type) {
        return ITEM_TYPES.containsKey(type) || TRADE_MISMATCH.equals(type);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 정상 지급과 대사 불일치, 지급 점검·보류 사유별 현재 건수를 전체 기간 기준으로 셉니다.
     */
    public SettlementIssueSummaryResponse countAll() {
        List<SettlementIssueSummaryResponse.TypeCount> counts = new ArrayList<>();
        ITEM_TYPES.forEach((type, def) -> {
            if ("PAID".equals(type)) {
                counts.add(new SettlementIssueSummaryResponse.TypeCount(type, def[0], count(type)));
                counts.add(new SettlementIssueSummaryResponse.TypeCount(TRADE_MISMATCH, "대사 불일치",
                    count(TRADE_MISMATCH)));
            } else {
                counts.add(new SettlementIssueSummaryResponse.TypeCount(type, def[0], count(type)));
            }
        });
        return new SettlementIssueSummaryResponse(counts);
    }

    private long count(String type) {
        if (TRADE_MISMATCH.equals(type)) {
            return bank.queryForObject("""
                SELECT COUNT(*) FROM bank_settlement_db.trade_reconciliations WHERE trade_status = 'MISMATCHED'
                """, Long.class);
        }
        return bank.queryForObject("SELECT COUNT(*) " + ITEM_FROM + " WHERE " + ITEM_TYPES.get(type)[1], Long.class);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 고른 유형에 해당하는 건을 최근 순으로 한 페이지 조회하고, 판매자·주문·금액·사유를 함께 돌려줍니다.
     */
    public SettlementIssueListResponse findPage(String type, int page, int size) {
        long total = count(type);
        if ((long) page * size >= total) {
            return new SettlementIssueListResponse(type, List.of(), page, size, total);
        }
        List<SettlementIssueListResponse.IssueRow> rows;
        if (TRADE_MISMATCH.equals(type)) {
            rows = bank.query("""
                SELECT tr.trade_reconciliation_id, o.order_id, tr.trade_reason, tr.platform_pg_expected_amount,
                       tr.pg_approved_amount, tr.checked_at
                FROM bank_settlement_db.trade_reconciliations tr
                JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
                WHERE tr.trade_status = 'MISMATCHED'
                ORDER BY tr.trade_reconciliation_id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> new SettlementIssueListResponse.IssueRow(
                    "대사 " + rs.getLong("trade_reconciliation_id"), null, null, rs.getString("order_id"),
                    amount(rs, "platform_pg_expected_amount"), "ORDER", null, null,
                    rs.getString("trade_reason") + " (플랫폼 " + amount(rs, "platform_pg_expected_amount")
                        + "원 / PG 승인 " + amount(rs, "pg_approved_amount") + "원)",
                    utc(rs, "checked_at")), size, (long) page * size);
        } else {
            rows = bank.query("""
                SELECT i.seller_settlement_item_id, p.platform_name, m.merchant_name, o.order_id,
                       -- 정산 계산 전(이용 전·계약 미확인 등)이면 정산액이 없어 거래 금액을 대신 보여 줍니다.
                       COALESCE(i.seller_settlement_amount, o.order_amount_krw - o.canceled_amount_krw) amount,
                       i.seller_settlement_amount IS NULL order_amount,
                       i.scheduled_payout_date, r.external_request_id,
                       """ + reasonSql(type) + """
                        reason,
                       COALESCE(pc.checked_at, i.checked_at) checked_at
                """ + ITEM_FROM + " WHERE " + ITEM_TYPES.get(type)[1]
                    + " ORDER BY i.seller_settlement_item_id DESC LIMIT ? OFFSET ?",
                this::mapItem, size, (long) page * size);
        }
        return new SettlementIssueListResponse(type, rows, page, size, total);
    }

    /** 지급 점검 사유 코드를 화면에서 읽을 수 있는 한국어로 바꿉니다. 모르는 코드는 그대로 둡니다. */
    private static final Map<String, String> REASONS = Map.of(
        "RECIPIENT_ACCOUNT_INVALID", "받는 계좌 확인 안 됨",
        "PAYOUT_NOT_DUE", "지급 예정일 전",
        "PAYOUT_INSTRUCTION_EXISTS", "이미 지급 지시가 있음(재지급 차단)",
        "FUND_INSUFFICIENT", "PG 재원 부족",
        "SERVICE_NOT_COMPLETED", "서비스 이용 전");

    private static String readable(String reason) {
        if (reason == null) return null;
        String text = reason;
        for (var entry : REASONS.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        return text.replace("[", "").replace("]", "").replace("\"", "");
    }

    private static String reasonSql(String type) {
        String[] def = ITEM_TYPES.get(type);
        return def.length > 2 ? def[2] : """
            COALESCE(pc.reason_detail, NULLIF(CAST(pc.reason_codes AS CHAR), '[]'),
                     i.eligibility_reason, i.calculation_reason)""";
    }

    private SettlementIssueListResponse.IssueRow mapItem(ResultSet rs, int index) throws SQLException {
        var date = rs.getDate("scheduled_payout_date");
        return new SettlementIssueListResponse.IssueRow("항목 " + rs.getLong("seller_settlement_item_id"),
            rs.getString("platform_name"), rs.getString("merchant_name"), rs.getString("order_id"),
            amount(rs, "amount"), rs.getBoolean("order_amount") ? "ORDER" : "SETTLEMENT",
            date == null ? null : date.toLocalDate().toString(),
            rs.getString("external_request_id"), readable(rs.getString("reason")), utc(rs, "checked_at"));
    }

    private static String amount(ResultSet rs, String column) throws SQLException {
        var value = rs.getBigDecimal(column);
        return value == null ? null : value.toPlainString();
    }

    private static String utc(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }
}
