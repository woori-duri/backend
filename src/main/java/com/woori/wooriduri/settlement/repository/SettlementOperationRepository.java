/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 은행 정산 요청과 판매자 항목의 운영 조회 데이터를 읽습니다.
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

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 요청별 정산 항목과 판매자 지급 완료 수를 중복 합산 없이 조회합니다.
     */
    public SettlementOperationListResponse findRequests(String platformName, String status,
            LocalDate from, LocalDate to, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (platformName != null) {
            where.append(" AND LOWER(p.platform_name) LIKE LOWER(?) ESCAPE '!'");
            args.add("%" + platformName.replace("!", "!!").replace("%", "!%")
                    .replace("_", "!_") + "%");
        }
        if (status != null) {
            where.append(" AND r.status = ?");
            args.add(status);
        }
        if (from != null) {
            where.append(" AND r.received_at >= ?");
            args.add(from.atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        }
        if (to != null) {
            where.append(" AND r.received_at < ?");
            args.add(to.plusDays(1).atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        }
        long total = bank.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.settlement_request r
            JOIN bank_settlement_db.platform p ON p.platform_id = r.platform_id
            """ + where,
                Long.class, args.toArray());
        if ((long) page * size >= total) {
            return new SettlementOperationListResponse(List.of(), page, size, total);
        }
        args.add(size);
        args.add((long) page * size);
        var rows = bank.query("""
            SELECT r.request_id, r.external_request_id, r.received_at, r.status,
                   p.platform_name, COALESCE(a.item_count, 0) item_count,
                   COALESCE(a.approved_count, 0) approved_count,
                   COALESCE(a.held_count, 0) held_count,
                   COALESCE(a.paid_count, 0) paid_count,
                   COALESCE(a.base_amount, 0) base_amount,
                   COALESCE(a.seller_amount, 0) seller_amount
            FROM bank_settlement_db.settlement_request r
            JOIN bank_settlement_db.platform p ON p.platform_id = r.platform_id
            LEFT JOIN (
                SELECT i.request_id, COUNT(*) item_count,
                       SUM(i.approval_status = 'APPROVED') approved_count,
                       SUM(i.approval_status = 'HELD' OR i.eligibility_status = 'HELD'
                           OR i.calculation_status = 'BLOCKED') held_count,
                       SUM(CASE WHEN payout.status = 'PAID' THEN 1 ELSE 0 END) paid_count,
                       SUM(COALESCE(i.settlement_base_amount, 0)) base_amount,
                       SUM(COALESCE(i.seller_settlement_amount, 0)) seller_amount
                FROM bank_settlement_db.seller_settlement_items i
                LEFT JOIN bank_settlement_db.settlement_payout_instruction payout
                  ON payout.seller_settlement_item_id = i.seller_settlement_item_id
                 AND payout.recipient_type = 'MERCHANT'
                GROUP BY i.request_id
            ) a ON a.request_id = r.request_id
            """ + where + " ORDER BY r.received_at DESC, r.request_id DESC LIMIT ? OFFSET ?",
            this::mapRequest, args.toArray());
        return new SettlementOperationListResponse(rows, page, size, total);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 선택한 요청의 정산 항목을 원거래와 수취인별 지급 상태에 연결합니다.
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
                   platform_payout.status platform_payout_status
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
            WHERE i.request_id = ?
            ORDER BY i.seller_settlement_item_id DESC LIMIT ? OFFSET ?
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
            row.getBigDecimal("seller_amount").toPlainString());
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
            row.getString("merchant_payout_status"), row.getString("platform_payout_status"));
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
