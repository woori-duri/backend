/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 대시보드에 필요한 정산 항목·지급(입점사·플랫폼 수수료 송금)·환불·PG 결제 현황을 은행 DB에서 읽기 전용으로 조회합니다.
 */
package com.woori.wooriduri.analytics.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DashboardRepository {
    /** 판매자 지급이 계정계 송금 성공으로 끝난 정산 항목. */
    private static final String PAID = """
        EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                WHERE pi.seller_settlement_item_id = i.seller_settlement_item_id
                  AND pi.recipient_type = 'MERCHANT' AND pi.status = 'PAID')""";
    /** 승인됐고 아직 안 나갔으며 보류가 아닌, 지급일을 기다리는 항목. */
    private static final String DUE = """
        i.approval_status = 'APPROVED' AND i.scheduled_payout_date IS NOT NULL
        AND (pc.payout_status IS NULL OR pc.payout_status NOT IN ('HELD', 'EXCLUDED'))
        AND NOT""" + " " + PAID;

    public record Amount(long count, BigDecimal amount) {
        public static final Amount ZERO = new Amount(0, BigDecimal.ZERO);
    }
    public record Platform(long platformId, String code, String name) {}
    public record Merchant(long merchantId, long platformId, String code, String name, String status) {}
    /** 시각은 모두 UTC입니다. */
    public record Item(long itemId, long merchantId, String merchantName, String eligibilityStatus,
                       String eligibilityReason, String approvalStatus, LocalDate scheduledPayoutDate,
                       BigDecimal settlementAmount, BigDecimal orderAmount, String orderId,
                       LocalDateTime orderedAt, LocalDateTime serviceCompletedAt, String payoutStatus,
                       String sellerCheckStatus, LocalDateTime paidAt, BigDecimal paidAmount,
                       BigDecimal platformFee, BigDecimal platformPaidAmount, BigDecimal settlementBase,
                       BigDecimal discount, BigDecimal pgFee) {}

    private final JdbcTemplate bank;

    public DashboardRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 기간 안 날짜별로 지급일이 됐지만 아직 안 나간 승인 건의 건수·금액을 셉니다. platformId가 있으면 그 플랫폼만 봅니다.
     */
    public Map<LocalDate, Amount> dueByDate(LocalDate from, LocalDate to, Long platformId, Long merchantId) {
        var result = new LinkedHashMap<LocalDate, Amount>();
        var args = new ArrayList<Object>(List.of(from, to));
        String scope = scope(platformId, merchantId, args);
        bank.query("""
            SELECT i.scheduled_payout_date d, COUNT(*) c, COALESCE(SUM(i.seller_settlement_amount), 0) a
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.settlement_request r ON r.request_id = i.request_id
            LEFT JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id = i.seller_settlement_item_id
            WHERE i.scheduled_payout_date BETWEEN ? AND ? AND\s""" + DUE + scope + " GROUP BY i.scheduled_payout_date",
            rs -> { result.put(rs.getObject("d", LocalDate.class), new Amount(rs.getLong("c"), rs.getBigDecimal("a"))); },
            args.toArray());
        return result;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 지급일이 기준일 이하이고 보류도 아닌데 아직 지급되지 않은 처리 지연 건수를 셉니다.
     */
    public long delayed(LocalDate asOf) {
        return bank.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items i
            LEFT JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id = i.seller_settlement_item_id
            WHERE i.scheduled_payout_date <= ? AND\s""" + DUE, Long.class, asOf);
    }

    /** 송금 지시는 나갔지만 계정계 결과(성공·실패·취소)가 아직 확정되지 않은 판매자 지급 건수. */
    public long transferPending() {
        return bank.queryForObject("""
            SELECT COUNT(*) FROM bank_settlement_db.settlement_payout_instruction
            WHERE recipient_type = 'MERCHANT' AND status NOT IN ('PAID', 'CANCELED', 'FAILED')
            """, Long.class);
    }

    public Optional<Platform> platform(long platformId) {
        return bank.query("""
            SELECT platform_id, platform_code, platform_name FROM bank_settlement_db.platform WHERE platform_id = ?
            """, (rs, i) -> new Platform(rs.getLong(1), rs.getString(2), rs.getString(3)), platformId)
            .stream().findFirst();
    }

    public Optional<Merchant> merchant(long merchantId) {
        return merchants("m.merchant_id = ?", merchantId).stream().findFirst();
    }

    public List<Merchant> merchantsOf(long platformId) {
        return merchants("m.platform_id = ?", platformId);
    }

    private List<Merchant> merchants(String where, long id) {
        return bank.query("SELECT m.merchant_id, m.platform_id, m.merchant_code, m.merchant_name, m.status "
                + "FROM bank_settlement_db.merchant m WHERE " + where + " ORDER BY m.merchant_code",
            (rs, i) -> new Merchant(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5)), id);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 한 플랫폼(입점사를 주면 그 입점사만)의 정산 항목을 주문·지급 점검·입점사 송금 결과·정산 계산 내역(기준액·할인·PG 수수료·플랫폼 수수료)과 함께 읽습니다.
     */
    public List<Item> items(long platformId, Long merchantId) {
        var args = new ArrayList<Object>(List.of(platformId));
        String merchant = "";
        if (merchantId != null) {
            merchant = " AND i.merchant_id = ?";
            args.add(merchantId);
        }
        return bank.query("""
            SELECT i.seller_settlement_item_id, i.merchant_id, m.merchant_name, i.eligibility_status,
                   i.eligibility_reason, i.approval_status, i.scheduled_payout_date, i.seller_settlement_amount,
                   o.order_amount_krw - o.canceled_amount_krw AS order_amount, o.order_id, o.ordered_at,
                   o.service_completed_at, pc.payout_status, pc.seller_check_status,
                   paid.completed_at AS paid_at, paid.amount AS paid_amount,
                   i.platform_fee_amount, platform_paid.amount AS platform_paid_amount,
                   i.settlement_base_amount, i.seller_discount_burden_amount, i.seller_pg_fee_burden_amount
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.settlement_request r ON r.request_id = i.request_id
            LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id = i.merchant_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
            LEFT JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id = i.seller_settlement_item_id
            LEFT JOIN (SELECT pi.seller_settlement_item_id, MAX(t.completed_at) completed_at, SUM(t.amount) amount
                       FROM bank_settlement_db.settlement_payout_instruction pi
                       JOIN bank_core_db.core_transfer t ON t.payout_id = pi.payout_id AND t.status = 'SUCCEEDED'
                       WHERE pi.recipient_type = 'MERCHANT' AND pi.status = 'PAID'
                       GROUP BY pi.seller_settlement_item_id) paid
                   ON paid.seller_settlement_item_id = i.seller_settlement_item_id
            LEFT JOIN (SELECT pi.seller_settlement_item_id, SUM(t.amount) amount
                       FROM bank_settlement_db.settlement_payout_instruction pi
                       JOIN bank_core_db.core_transfer t ON t.payout_id = pi.payout_id AND t.status = 'SUCCEEDED'
                       WHERE pi.recipient_type = 'PLATFORM' AND pi.status = 'PAID'
                       GROUP BY pi.seller_settlement_item_id) platform_paid
                   ON platform_paid.seller_settlement_item_id = i.seller_settlement_item_id
            WHERE r.platform_id = ?""" + merchant + " ORDER BY o.ordered_at DESC, i.seller_settlement_item_id DESC",
            DashboardRepository::item, args.toArray());
    }

    private static Item item(ResultSet rs, int row) throws SQLException {
        return new Item(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
            rs.getString(6), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8), rs.getBigDecimal(9),
            rs.getString(10), rs.getObject(11, LocalDateTime.class), rs.getObject(12, LocalDateTime.class),
            rs.getString(13), rs.getString(14), rs.getObject(15, LocalDateTime.class), rs.getBigDecimal(16),
            rs.getBigDecimal(17), rs.getBigDecimal(18), rs.getBigDecimal(19), rs.getBigDecimal(20),
            rs.getBigDecimal(21));
    }

    /** UTC 구간 [from, to) 안에 주문한 건(취소 금액 제외)과 그중 서비스 이용이 끝난 건. merchantCode가 있으면 그 입점사만. */
    public long[] orders(String platformCode, String merchantCode, LocalDateTime from, LocalDateTime to,
                         BigDecimal[] amount) {
        var args = new ArrayList<Object>(List.of(platformCode, from, to));
        String merchant = "";
        if (merchantCode != null) {
            merchant = " AND merchant_id = ?";
            args.add(merchantCode);
        }
        long[] counts = new long[2];
        bank.query("""
            SELECT COUNT(*), COALESCE(SUM(order_amount_krw - canceled_amount_krw), 0),
                   COALESCE(SUM(order_status = 'COMPLETED'), 0)
            FROM bank_interface_db.interface_platform_order
            WHERE platform_id = ? AND ordered_at >= ? AND ordered_at < ?""" + merchant, rs -> {
            counts[0] = rs.getLong(1);
            amount[0] = rs.getBigDecimal(2);
            counts[1] = rs.getLong(3);
        }, args.toArray());
        return counts;
    }

    /** UTC 구간 [from, to) 안에 PG가 승인한 결제의 건수·금액(플랫폼 전체). */
    public Amount pgPayments(String platformCode, LocalDateTime from, LocalDateTime to) {
        return bank.queryForObject("""
            SELECT COUNT(*), COALESCE(SUM(amount_krw), 0) FROM bank_interface_db.interface_pg_payment
            WHERE platform_id = ? AND approved_at >= ? AND approved_at < ?
            """, (rs, i) -> new Amount(rs.getLong(1), rs.getBigDecimal(2)), platformCode, from, to);
    }

    /** 고객 환불이 끝난 건(입점사 코드를 주면 그 입점사만). */
    public Amount refunds(String platformCode, String merchantCode) {
        var args = new ArrayList<Object>(List.of(platformCode));
        String merchant = "";
        if (merchantCode != null) {
            merchant = " AND o.merchant_id = ?";
            args.add(merchantCode);
        }
        return bank.queryForObject("""
            SELECT COUNT(*), COALESCE(SUM(rf.amount), 0) FROM bank_settlement_db.settlement_refund rf
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = rf.order_record_id
            WHERE rf.status IN ('COMPLETED', 'BANK_RETURNED') AND o.platform_id = ?""" + merchant,
            (rs, i) -> new Amount(rs.getLong(1), rs.getBigDecimal(2)), args.toArray());
    }

    private static String scope(Long platformId, Long merchantId, List<Object> args) {
        StringBuilder sql = new StringBuilder();
        if (platformId != null) {
            sql.append(" AND r.platform_id = ?");
            args.add(platformId);
        }
        if (merchantId != null) {
            sql.append(" AND i.merchant_id = ?");
            args.add(merchantId);
        }
        return sql.toString();
    }
}
