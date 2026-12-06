/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 운영자·입점자 화면(입점사 관리·정산 명세·지급 계좌)에 필요한 입점사 계좌·계약과 지급 완료 정산 금액을 은행 DB에서 읽기 전용으로 조회합니다(입점사 하나로 좁힐 수 있음).
 */
package com.woori.wooriduri.analytics.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PlatformViewRepository {
    /** 계좌번호는 읽지 않습니다. contract는 입점사마다 승인된 계약 중 가장 최근 것, 없으면 가장 최근 계약입니다. */
    public record MerchantInfo(long merchantId, String code, String name, String status, String bankName,
                               boolean accountVerified, String accountStatus, String contractVersion,
                               String contractStatus, Integer feeBps, String settlementCycle, String confirmRule,
                               String accountHolder) {}
    /** 시각은 모두 UTC. */
    public record PaidLine(long merchantId, String merchantName, long count, BigDecimal base, BigDecimal discount,
                           BigDecimal pgFee, BigDecimal platformFee, BigDecimal seller, BigDecimal platformPayout,
                           LocalDateTime serviceFrom, LocalDateTime serviceTo) {}
    public record PaidItem(long itemId, String orderId, String merchantName, LocalDateTime usedAt, BigDecimal base,
                           BigDecimal platformFee, BigDecimal seller, LocalDateTime paidAt) {}

    /** 판매자 송금이 계정계에서 성공한 항목과 그 성공 시각. */
    private static final String PAID_JOIN = """
        JOIN (SELECT pi.seller_settlement_item_id, MAX(t.completed_at) paid_at
              FROM bank_settlement_db.settlement_payout_instruction pi
              JOIN bank_core_db.core_transfer t ON t.payout_id = pi.payout_id AND t.status = 'SUCCEEDED'
              WHERE pi.recipient_type = 'MERCHANT' AND pi.status = 'PAID'
              GROUP BY pi.seller_settlement_item_id) paid ON paid.seller_settlement_item_id = i.seller_settlement_item_id
        JOIN bank_settlement_db.merchant m ON m.merchant_id = i.merchant_id
        JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = i.trade_reconciliation_id
        JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
        """;
    private static final String IN_WINDOW = " WHERE m.platform_id = ? AND paid.paid_at > ? AND paid.paid_at <= ?";

    private final JdbcTemplate bank;

    public PlatformViewRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public List<MerchantInfo> merchants(long platformId) {
        return bank.query("""
            SELECT m.merchant_id, m.merchant_code, m.merchant_name, m.status, a.bank_name, a.is_verified, a.status,
                   c.contract_version, c.status, c.fee_bps, c.settlement_cycle, c.confirm_rule, a.account_holder
            FROM bank_settlement_db.merchant m
            LEFT JOIN bank_settlement_db.settlement_account a ON a.account_id = m.settlement_account_id
            LEFT JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id = (
                SELECT c2.contract_id FROM bank_settlement_db.platform_merchant_contract c2
                WHERE c2.merchant_id = m.merchant_id AND c2.platform_id = m.platform_id
                ORDER BY c2.status = 'APPROVED' DESC, c2.contract_id DESC LIMIT 1)
            WHERE m.platform_id = ?
            ORDER BY m.merchant_code
            """, (rs, i) -> new MerchantInfo(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getBoolean(6), rs.getString(7), rs.getString(8), rs.getString(9),
                (Integer) rs.getObject(10, Integer.class), rs.getString(11), rs.getString(12), rs.getString(13)),
            platformId);
    }

    /** 지급 처리 구간(from 초과 ~ to 이하, UTC) 안에 송금이 끝난 항목을 입점사별로 합칩니다. */
    public List<PaidLine> paidByMerchant(long platformId, LocalDateTime from, LocalDateTime to) {
        return bank.query("""
            SELECT m.merchant_id, m.merchant_name, COUNT(*), SUM(i.settlement_base_amount),
                   SUM(i.seller_discount_burden_amount), SUM(i.seller_pg_fee_burden_amount), SUM(i.platform_fee_amount),
                   SUM(i.seller_settlement_amount), SUM(i.platform_payout_amount),
                   MIN(o.service_completed_at), MAX(o.service_completed_at)
            FROM bank_settlement_db.seller_settlement_items i
            """ + PAID_JOIN + IN_WINDOW + " GROUP BY m.merchant_id, m.merchant_name, m.merchant_code ORDER BY m.merchant_code",
            (rs, i) -> new PaidLine(rs.getLong(1), rs.getString(2), rs.getLong(3), money(rs.getBigDecimal(4)),
                money(rs.getBigDecimal(5)), money(rs.getBigDecimal(6)), money(rs.getBigDecimal(7)),
                money(rs.getBigDecimal(8)), money(rs.getBigDecimal(9)),
                rs.getObject(10, LocalDateTime.class), rs.getObject(11, LocalDateTime.class)),
            platformId, from, to);
    }

    /** merchantId가 있으면 그 입점사 것만 셉니다. */
    public long paidItemCount(long platformId, Long merchantId, LocalDateTime from, LocalDateTime to) {
        Long n = bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items i "
            + PAID_JOIN + IN_WINDOW + merchantFilter(merchantId), Long.class, args(platformId, merchantId, from, to));
        return n == null ? 0 : n;
    }

    /** merchantId가 있으면 그 입점사 것만 읽습니다. */
    public List<PaidItem> paidItems(long platformId, Long merchantId, LocalDateTime from, LocalDateTime to,
                                    int page, int size) {
        return bank.query("""
            SELECT i.seller_settlement_item_id, o.order_id, m.merchant_name, o.service_completed_at,
                   i.settlement_base_amount, i.platform_fee_amount, i.seller_settlement_amount, paid.paid_at
            FROM bank_settlement_db.seller_settlement_items i
            """ + PAID_JOIN + IN_WINDOW + merchantFilter(merchantId)
                + " ORDER BY m.merchant_code, o.service_completed_at, i.seller_settlement_item_id"
                + " LIMIT ? OFFSET ?",
            (rs, i) -> new PaidItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getObject(4, LocalDateTime.class), money(rs.getBigDecimal(5)), money(rs.getBigDecimal(6)),
                money(rs.getBigDecimal(7)), rs.getObject(8, LocalDateTime.class)),
            args(platformId, merchantId, from, to, size, (long) page * size));
    }

    private static String merchantFilter(Long merchantId) {
        return merchantId == null ? "" : " AND m.merchant_id = ?";
    }

    /** 순서: 플랫폼, 구간 시작·끝, (입점사), 나머지. IN_WINDOW 뒤에 입점사 조건이 붙는 순서와 같습니다. */
    private static Object[] args(long platformId, Long merchantId, LocalDateTime from, LocalDateTime to, Object... rest) {
        var all = new java.util.ArrayList<Object>(List.of(platformId, from, to));
        if (merchantId != null) all.add(merchantId);
        all.addAll(List.of(rest));
        return all.toArray();
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
