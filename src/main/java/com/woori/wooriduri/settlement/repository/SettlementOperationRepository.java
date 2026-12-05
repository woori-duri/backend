/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 은행 정산 요청과 판매자 항목의 운영 조회 데이터를 읽습니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 정산 요청 상태를 항목 상태(지급 완료·보류·진행 중)로 계산해 돌려주도록 바꿨습니다.
 */
package com.woori.wooriduri.settlement.repository;

import com.woori.wooriduri.settlement.dto.SettlementItemListResponse;
import com.woori.wooriduri.settlement.dto.SettlementOperationListResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementOperationRepository {
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private final JdbcTemplate bank;

    public SettlementOperationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /** 항목 하나가 끝났는지(지급 완료·정산 제외·취소). 지급 지시·점검이 없는 항목도 참/거짓이 되게 <=>를 쓴다. */
    private static final String ITEM_DONE = """
        (payout.status <=> 'PAID' OR i.eligibility_status = 'EXCLUDED' OR i.approval_status = 'CANCELED')""";
    /** 사람이 확인해야 멈춰 있는 항목(보류·계산 차단·지급 점검 보류). 이용 대기·지급일 대기는 저절로 진행되므로 포함하지 않는다. */
    private static final String ITEM_STUCK = """
        (i.approval_status = 'HELD' OR i.eligibility_status = 'HELD'
         OR (i.calculation_status = 'BLOCKED' AND i.eligibility_status <> 'WAITING_USAGE')
         OR pc.payout_status <=> 'HELD')""";
    /** 요청 목록 한 줄(요청 상태는 항목 상태로 계산). 바깥 조건은 q.* 로 건다. */
    private static final String REQUEST_ROWS = """
        SELECT r.request_id, r.external_request_id, r.received_at, p.platform_name,
               CASE WHEN COALESCE(a.item_count, 0) = 0 THEN r.status
                    WHEN a.done_count = a.item_count THEN 'COMPLETED'
                    WHEN a.done_count + a.stuck_count = a.item_count THEN 'HELD'
                    ELSE 'PROCESSING' END status,
               COALESCE(a.item_count, 0) item_count,
               COALESCE(a.approved_count, 0) approved_count,
               COALESCE(a.held_count, 0) held_count,
               COALESCE(a.paid_count, 0) paid_count,
               COALESCE(a.base_amount, 0) base_amount,
               COALESCE(a.seller_amount, 0) seller_amount,
               hr.reasons hold_reasons
        FROM bank_settlement_db.settlement_request r
        JOIN bank_settlement_db.platform p ON p.platform_id = r.platform_id
        LEFT JOIN (
            SELECT i.request_id, COUNT(*) item_count,
                   SUM(i.approval_status = 'APPROVED') approved_count,
                   -- 보류 = 끝나지 않았고 사람이 확인해야 하는 항목(보류 사유 열의 건수 합과 같음). 이용 대기는 포함하지 않는다.
                   SUM(NOT""" + ITEM_DONE + " AND " + ITEM_STUCK + """
        ) held_count,
                   SUM(CASE WHEN payout.status = 'PAID' THEN 1 ELSE 0 END) paid_count,
                   SUM(""" + ITEM_DONE + """
        ) done_count,
                   SUM(NOT""" + ITEM_DONE + " AND " + ITEM_STUCK + """
        ) stuck_count,
                   SUM(COALESCE(i.settlement_base_amount, 0)) base_amount,
                   SUM(COALESCE(i.seller_settlement_amount, 0)) seller_amount
            FROM bank_settlement_db.seller_settlement_items i
            LEFT JOIN bank_settlement_db.settlement_payout_instruction payout
              ON payout.seller_settlement_item_id = i.seller_settlement_item_id
             AND payout.recipient_type = 'MERCHANT'
            LEFT JOIN bank_settlement_db.payout_checks pc
              ON pc.seller_settlement_item_id = i.seller_settlement_item_id
            GROUP BY i.request_id
        ) a ON a.request_id = r.request_id
        LEFT JOIN (
            SELECT x.request_id, GROUP_CONCAT(CONCAT(x.reason, '|', x.n) ORDER BY x.n DESC SEPARATOR ',') reasons
            FROM (
                SELECT i.request_id,
                       CASE WHEN i.eligibility_status = 'HELD' THEN SUBSTRING_INDEX(i.eligibility_reason, ':', 1)
                            WHEN i.approval_status = 'HELD' THEN 'APPROVAL_HELD'
                            WHEN i.calculation_status = 'BLOCKED' THEN SUBSTRING_INDEX(i.calculation_reason, ':', 1)
                            ELSE JSON_UNQUOTE(JSON_EXTRACT(pc.reason_codes, '$[0]')) END reason,
                       COUNT(*) n
                FROM bank_settlement_db.seller_settlement_items i
                LEFT JOIN bank_settlement_db.settlement_payout_instruction payout
                  ON payout.seller_settlement_item_id = i.seller_settlement_item_id
                 AND payout.recipient_type = 'MERCHANT'
                LEFT JOIN bank_settlement_db.payout_checks pc
                  ON pc.seller_settlement_item_id = i.seller_settlement_item_id
                WHERE NOT""" + ITEM_DONE + " AND " + ITEM_STUCK + """

                GROUP BY 1, 2
            ) x
            GROUP BY x.request_id
        ) hr ON hr.request_id = r.request_id
        """;

    /** 보류 사유 코드를 화면 문구로 바꿉니다(문제 유형별 현황과 같은 이름). 모르는 코드는 그대로 둡니다. */
    private static final java.util.Map<String, String> HOLD_LABELS = java.util.Map.ofEntries(
        java.util.Map.entry("APPROVED_CONTRACT_NOT_FOUND", "승인 계약 미확인"),
        java.util.Map.entry("PARTICIPANT_NOT_ACTIVE", "거래 정지 업체"),
        java.util.Map.entry("RECIPIENT_ACCOUNT_INVALID", "계좌 오류"),
        java.util.Map.entry("TRADE_MISMATCHED", "대사 불일치"),
        java.util.Map.entry("TRADE_OR_REFUND_HELD", "거래·환불 보류"),
        java.util.Map.entry("LINKED_CONTRACT_INVALID", "계약 확인 필요"),
        java.util.Map.entry("APPROVAL_HELD", "승인 보류"),
        java.util.Map.entry("FUND_INSUFFICIENT", "잔액 부족"),
        java.util.Map.entry("SERVICE_NOT_COMPLETED", "서비스 이용 전"),
        java.util.Map.entry("CONFIRM_DAYS_NOT_ELAPSED", "정산 확정일 전"),
        java.util.Map.entry("PAYOUT_NOT_DUE", "지급 예정일 전"),
        java.util.Map.entry("RECONCILIATION_REQUIRED", "대사 확인 필요"),
        java.util.Map.entry("PAYMENT_NOT_RECEIVED", "결제 미수신"),
        java.util.Map.entry("PAYMENT_NOT_APPROVED", "결제 미승인"),
        java.util.Map.entry("TRADE_IDENTITY_OR_AMOUNT_MISMATCH", "거래 정보·금액 불일치"),
        java.util.Map.entry("COMPLETION_EVENT_MISMATCH", "이용 완료 정보 불일치"),
        java.util.Map.entry("CONFIRM_RULE_INVALID", "계약 정산 기준 오류"),
        java.util.Map.entry("ORDER_STATUS_INVALID", "주문 상태 오류"),
        java.util.Map.entry("TRADE_CANCELED_OR_REFUNDED", "취소·환불됨"));

    /** "CODE: 설명" 또는 "CODE" 형태의 사유를 화면 문구로 바꿉니다. 모르는 코드는 설명 부분(없으면 코드)을 씁니다. */
    static String itemReasonText(String reason) {
        if (reason == null || reason.isBlank()) return null;
        int colon = reason.indexOf(':');
        String code = (colon < 0 ? reason : reason.substring(0, colon)).trim();
        String label = HOLD_LABELS.get(code);
        if (label != null) return label;
        return colon < 0 ? reason : reason.substring(colon + 1).trim();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: "코드|건수,코드|건수" 형태의 보류 사유 묶음을 "승인 계약 미확인 3건, 계좌 오류 1건" 문장으로 바꿉니다.
     */
    static String holdReasonText(String packed) {
        if (packed == null || packed.isBlank()) return null;
        var parts = new ArrayList<String>();
        for (String entry : packed.split(",")) {
            int bar = entry.lastIndexOf('|');
            if (bar < 0) continue;
            String code = entry.substring(0, bar);
            parts.add(HOLD_LABELS.getOrDefault(code, code) + " " + entry.substring(bar + 1) + "건");
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 요청별 정산 항목과 판매자 지급 완료 수를 중복 합산 없이 조회합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 요청 상태를 저장된 값 대신 항목 상태로 계산합니다. 모든 항목이 끝나면 완료, 끝난 건 외에 사람이 확인할 보류 건만 남으면 보류,
     *       아직 저절로 진행될 건(지급 대기·이용 대기 등)이 있으면 처리 중이며, 상태 조건도 이 계산값으로 거릅니다.
     */
    public SettlementOperationListResponse findRequests(String platformName, String status,
            LocalDate from, LocalDate to, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (platformName != null) {
            where.append(" AND LOWER(q.platform_name) LIKE LOWER(?) ESCAPE '!'");
            args.add("%" + platformName.replace("!", "!!").replace("%", "!%")
                    .replace("_", "!_") + "%");
        }
        if (status != null) {
            where.append(" AND q.status = ?");
            args.add(status);
        }
        if (from != null) {
            where.append(" AND q.received_at >= ?");
            args.add(from.atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        }
        if (to != null) {
            where.append(" AND q.received_at < ?");
            args.add(to.plusDays(1).atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        }
        long total = bank.queryForObject("SELECT COUNT(*) FROM (" + REQUEST_ROWS + ") q" + where,
                Long.class, args.toArray());
        if ((long) page * size >= total) {
            return new SettlementOperationListResponse(List.of(), page, size, total);
        }
        args.add(size);
        args.add((long) page * size);
        var rows = bank.query("SELECT q.* FROM (" + REQUEST_ROWS + ") q" + where
            + " ORDER BY q.received_at DESC, q.request_id DESC LIMIT ? OFFSET ?",
            this::mapRequest, args.toArray());
        return new SettlementOperationListResponse(rows, page, size, total);
    }

    /** 항목 묶음: 확인 필요(HELD) → 진행 중(IN_PROGRESS) → 끝남(DONE). 판매자 지급 지시 별칭은 merchant_payout. */
    private static final String ITEM_GROUP = "CASE WHEN " + ITEM_DONE.replace("payout.", "merchant_payout.")
        + " THEN 'DONE' WHEN " + ITEM_STUCK + " THEN 'HELD' ELSE 'IN_PROGRESS' END ";

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 선택한 요청의 정산 항목을 원거래와 수취인별 지급 상태에 연결합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 확인 필요 → 진행 중 → 끝남 순, 그 안에서는 판매자·주문 순으로 정렬하고, 사유를 한국어로, 정산 전 항목은 거래 금액을 함께 돌려줍니다.
     */
    public SettlementItemListResponse findItems(long requestId, int page, int size) {
        long total = bank.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items WHERE request_id = ?
            """, Long.class, requestId);
        if ((long) page * size >= total) {
            return new SettlementItemListResponse(List.of(), page, size, total);
        }
        var rows = bank.query("""
            SELECT i.seller_settlement_item_id, o.order_id, m.merchant_name, tr.trade_status,
                   tr.trade_reason,
                   i.eligibility_status, i.eligibility_reason, i.calculation_status,
                   i.calculation_reason, i.approval_status, i.settlement_base_amount,
                   i.platform_fee_amount, i.seller_settlement_amount, i.scheduled_payout_date,
                   merchant_payout.status merchant_payout_status,
                   platform_payout.status platform_payout_status,
                   """ + ITEM_GROUP + """
         item_group,
                   CASE WHEN merchant_payout.status <=> 'PAID' THEN NULL
                        WHEN i.eligibility_status = 'HELD' OR i.eligibility_status LIKE 'WAITING%'
                          OR i.eligibility_status = 'EXCLUDED' THEN i.eligibility_reason
                        WHEN i.calculation_status = 'BLOCKED' THEN i.calculation_reason
                        WHEN pc.payout_status IN ('HELD', 'WAITING') THEN JSON_UNQUOTE(JSON_EXTRACT(pc.reason_codes, '$[0]'))
                        ELSE NULL END reason_code,
                   o.order_amount_krw - o.canceled_amount_krw order_amount
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.trade_reconciliations tr
              ON tr.trade_reconciliation_id = i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o
              ON o.order_record_id = tr.platform_order_id
            LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id = i.merchant_id
            LEFT JOIN bank_settlement_db.settlement_payout_instruction merchant_payout
              ON merchant_payout.seller_settlement_item_id = i.seller_settlement_item_id
             AND merchant_payout.recipient_type = 'MERCHANT'
            LEFT JOIN bank_settlement_db.settlement_payout_instruction platform_payout
              ON platform_payout.seller_settlement_item_id = i.seller_settlement_item_id
             AND platform_payout.recipient_type = 'PLATFORM'
            LEFT JOIN bank_settlement_db.payout_checks pc
              ON pc.seller_settlement_item_id = i.seller_settlement_item_id
            WHERE i.request_id = ?
            ORDER BY FIELD(""" + ITEM_GROUP + """
        , 'HELD', 'IN_PROGRESS', 'DONE'), m.merchant_name, o.order_id,
                     i.seller_settlement_item_id
            LIMIT ? OFFSET ?
            """, this::mapItem, requestId, size, (long) page * size);
        return new SettlementItemListResponse(rows, page, size, total);
    }

    public boolean requestExists(long requestId) {
        return Boolean.TRUE.equals(bank.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM bank_settlement_db.settlement_request WHERE request_id = ?)
            """, Boolean.class, requestId));
    }

    private SettlementOperationListResponse.RequestRow mapRequest(ResultSet row, int index) throws SQLException {
        return new SettlementOperationListResponse.RequestRow(
            row.getString("request_id"), row.getString("external_request_id"),
            row.getString("platform_name"), utcText(row, "received_at"), row.getString("status"),
            row.getLong("item_count"), row.getLong("approved_count"), row.getLong("held_count"),
            row.getLong("paid_count"), row.getBigDecimal("base_amount").toPlainString(),
            row.getBigDecimal("seller_amount").toPlainString(), holdReasonText(row.getString("hold_reasons")));
    }

    private SettlementItemListResponse.ItemRow mapItem(ResultSet row, int index) throws SQLException {
        var date = row.getDate("scheduled_payout_date");
        return new SettlementItemListResponse.ItemRow(
            row.getString("seller_settlement_item_id"), row.getString("order_id"),
            row.getString("merchant_name"), row.getString("trade_status"), row.getString("trade_reason"),
            row.getString("eligibility_status"), row.getString("eligibility_reason"),
            row.getString("calculation_status"), row.getString("calculation_reason"),
            row.getString("approval_status"), textAmount(row, "settlement_base_amount"),
            textAmount(row, "platform_fee_amount"), textAmount(row, "seller_settlement_amount"),
            date == null ? null : date.toLocalDate().toString(),
            row.getString("merchant_payout_status"), row.getString("platform_payout_status"),
            row.getString("item_group"), itemReasonText(row.getString("reason_code")),
            row.getString("seller_settlement_amount") == null ? textAmount(row, "order_amount") : null);
    }

    private String textAmount(ResultSet row, String column) throws SQLException {
        var amount = row.getBigDecimal(column);
        return amount == null ? null : amount.toPlainString();
    }

    private String utcText(ResultSet row, String column) throws SQLException {
        LocalDateTime value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }
}
