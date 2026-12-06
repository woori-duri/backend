/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 정산 DB의 정산 문의 테이블에 입점자·플랫폼 문의를 저장하고, 요청자 범위·상태별 문의 목록과 건수를 조회하며 은행 처리 상태·답변을 기록합니다.
 */
package com.woori.wooriduri.settlement.repository;

import com.woori.wooriduri.settlement.dto.SettlementInquiryListResponse;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementInquiryRepository {
    /** 목록 조회 범위. 값이 null이면 그 조건을 걸지 않습니다. statuses가 비면 모든 상태입니다. */
    public record Filter(String requesterType, Long platformId, Long merchantId, List<String> statuses) {}
    /** 정산 건의 소속(입점사·플랫폼). */
    public record ItemOwner(long merchantId, long platformId) {}

    private static final String FROM = """
        FROM bank_settlement_db.settlement_inquiry q
        JOIN bank_settlement_db.platform p ON p.platform_id = q.platform_id
        LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id = q.merchant_id
        LEFT JOIN bank_settlement_db.seller_settlement_items i ON i.seller_settlement_item_id = q.seller_settlement_item_id
        LEFT JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = i.trade_reconciliation_id
        LEFT JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
        """;

    private final JdbcTemplate bank;

    public SettlementInquiryRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /** 입점사의 플랫폼 번호. 없는 입점사면 비어 있습니다. */
    public Optional<Long> platformOf(long merchantId) {
        return bank.query("SELECT platform_id FROM bank_settlement_db.merchant WHERE merchant_id = ?",
            (rs, i) -> rs.getLong(1), merchantId).stream().findFirst();
    }

    public boolean platformExists(long platformId) {
        Long n = bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.platform WHERE platform_id = ?",
            Long.class, platformId);
        return n != null && n > 0;
    }

    /** 정산 건이 어느 입점사·플랫폼 것인지. 없는 건이면 비어 있습니다. */
    public Optional<ItemOwner> ownerOf(long itemId) {
        return bank.query("""
            SELECT i.merchant_id, m.platform_id FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.merchant m ON m.merchant_id = i.merchant_id
            WHERE i.seller_settlement_item_id = ?
            """, (rs, n) -> new ItemOwner(rs.getLong(1), rs.getLong(2)), itemId).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 문의를 접수 상태(RECEIVED)로 저장하고 새 문의 번호를 돌려줍니다. 시각은 UTC로 저장합니다.
     */
    public long insert(String requesterType, long platformId, Long merchantId, Long itemId, String type, String content,
                       long userId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        bank.update(con -> {
            var ps = con.prepareStatement("""
                INSERT INTO bank_settlement_db.settlement_inquiry
                  (requester_type, platform_id, merchant_id, seller_settlement_item_id, inquiry_type, content, status,
                   created_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'RECEIVED', ?, ?, ?)
                """, java.sql.Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, requesterType);
            ps.setLong(2, platformId);
            ps.setObject(3, merchantId);
            ps.setObject(4, itemId);
            ps.setString(5, type);
            ps.setString(6, content);
            ps.setLong(7, userId);
            ps.setObject(8, now);
            ps.setObject(9, now);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public long count(Filter filter) {
        var args = new ArrayList<Object>();
        Long n = bank.queryForObject("SELECT COUNT(*) " + FROM + where(filter, args), Long.class, args.toArray());
        return n == null ? 0 : n;
    }

    /** 상태 조건을 뺀 범위 안의 상태별 건수. */
    public List<SettlementInquiryListResponse.StatusCount> countByStatus(Filter filter) {
        var args = new ArrayList<Object>();
        var all = new Filter(filter.requesterType(), filter.platformId(), filter.merchantId(), List.of());
        return bank.query("SELECT q.status, COUNT(*) " + FROM + where(all, args) + " GROUP BY q.status",
            (rs, i) -> new SettlementInquiryListResponse.StatusCount(rs.getString(1), rs.getLong(2)), args.toArray());
    }

    /** 최근 문의부터 한 페이지. */
    public List<SettlementInquiryListResponse.Inquiry> findPage(Filter filter, int page, int size) {
        var args = new ArrayList<Object>();
        String sql = """
            SELECT q.inquiry_id, q.requester_type, p.platform_name, m.merchant_name, q.inquiry_type,
                   q.seller_settlement_item_id, o.order_id, q.content, q.status, q.answer, q.created_at, q.answered_at
            """ + FROM + where(filter, args) + " ORDER BY q.created_at DESC, q.inquiry_id DESC LIMIT ? OFFSET ?";
        args.add(size);
        args.add((long) page * size);
        return bank.query(sql, (rs, i) -> new SettlementInquiryListResponse.Inquiry(rs.getLong(1), rs.getString(2),
            rs.getString(3), rs.getString(4), rs.getString(5), (Long) rs.getObject(6, Long.class), rs.getString(7),
            rs.getString(8), rs.getString(9), rs.getString(10), iso(rs.getObject(11, LocalDateTime.class)),
            iso(rs.getObject(12, LocalDateTime.class))), args.toArray());
    }

    /** 문의의 현재 상태. 없는 문의면 비어 있습니다. */
    public Optional<String> statusOf(long inquiryId) {
        return bank.query("SELECT status FROM bank_settlement_db.settlement_inquiry WHERE inquiry_id = ?",
            (rs, i) -> rs.getString(1), inquiryId).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 문의의 처리 상태를 바꾸고, 답변이 있으면 답변과 답변 시각을 함께 기록합니다(답변 없이 상태만 바꾸면 기존 답변은 유지).
     */
    public void updateStatus(long inquiryId, String status, String answer) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (answer == null) {
            bank.update("UPDATE bank_settlement_db.settlement_inquiry SET status = ?, updated_at = ? WHERE inquiry_id = ?",
                status, now, inquiryId);
        } else {
            bank.update("""
                UPDATE bank_settlement_db.settlement_inquiry
                SET status = ?, answer = ?, answered_at = ?, updated_at = ? WHERE inquiry_id = ?
                """, status, answer, now, now, inquiryId);
        }
    }

    private static String where(Filter f, List<Object> args) {
        var parts = new ArrayList<String>();
        if (f.requesterType() != null) { parts.add("q.requester_type = ?"); args.add(f.requesterType()); }
        if (f.platformId() != null) { parts.add("q.platform_id = ?"); args.add(f.platformId()); }
        if (f.merchantId() != null) { parts.add("q.merchant_id = ?"); args.add(f.merchantId()); }
        if (f.statuses() != null && !f.statuses().isEmpty()) {
            parts.add("q.status IN (" + String.join(",", java.util.Collections.nCopies(f.statuses().size(), "?")) + ")");
            args.addAll(f.statuses());
        }
        return parts.isEmpty() ? "" : " WHERE " + String.join(" AND ", parts);
    }

    private static String iso(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toString();
    }
}
