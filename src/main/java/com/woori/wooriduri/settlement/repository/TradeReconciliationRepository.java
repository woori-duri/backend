/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 중복 결제 참조를 실행당 한 번 집계하고 주문·결제 대사 결과를 페이지 단위로 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TradeReconciliationRepository {
    private final JdbcTemplate bank;

    public TradeReconciliationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public record Trade(long orderRecordId, Long paymentRecordId, String platformId, String orderId,
                        String expectedPaymentId, String paymentPlatformId, String paymentOrderId,
                        String orderCurrency, String paymentCurrency, String orderStatus, String paymentStatus,
                        String cancelStatus, BigDecimal orderAmount, BigDecimal paymentAmount,
                        BigDecimal orderCanceledAmount, BigDecimal paymentCanceledAmount,
                        long paymentReferenceCount, String inputSnapshot) {}
    public record ReconciledTrade(Trade trade, Long paymentRecordId, String status, String reason) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 페이지 경계를 넘는 중복 결제 참조 주문을 전체 범위에서 한 번 조회합니다.
     */
    public Set<Long> findDuplicatePaymentOrders() {
        return new HashSet<>(bank.queryForList("""
            SELECT o.order_record_id
            FROM bank_interface_db.interface_platform_order o
            JOIN (
                SELECT pg_id, pg_payment_id
                FROM bank_interface_db.interface_platform_order
                WHERE pg_payment_id IS NOT NULL
                GROUP BY pg_id, pg_payment_id HAVING COUNT(*) > 1
            ) duplicates ON duplicates.pg_id = o.pg_id AND duplicates.pg_payment_id = o.pg_payment_id
            """, Long.class));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 주문 PK 순서대로 결제 후보와 원천 버전을 읽고 실행 전체의 중복 참조 결과를 반영합니다.
     */
    public List<Trade> findAfter(long orderRecordId, int limit, Set<Long> duplicatePaymentOrders) {
        return bank.query("""
            SELECT o.order_record_id, p.payment_record_id, o.platform_id, o.order_id,
                   o.pg_payment_id AS expected_payment_id, p.platform_id AS payment_platform_id,
                   p.order_id AS payment_order_id, o.currency AS order_currency,
                   p.currency AS payment_currency, o.order_status, p.payment_status, o.cancel_status,
                   o.order_amount_krw, p.amount_krw, o.canceled_amount_krw, p.cancel_amount_krw,
                   JSON_OBJECT('order_record_id', o.order_record_id, 'order_revision', o.source_revision,
                       'order_source_message_id', o.source_message_id,
                       'payment_record_id', p.payment_record_id, 'payment_revision', p.source_revision,
                       'payment_source_message_id', p.source_message_id,
                       'platform_id', o.platform_id, 'order_id', o.order_id, 'pg_id', o.pg_id,
                       'expected_payment_id', o.pg_payment_id, 'payment_platform_id', p.platform_id,
                       'payment_order_id', p.order_id, 'order_status', o.order_status,
                       'payment_status', p.payment_status, 'cancel_status', o.cancel_status,
                       'order_amount', o.order_amount_krw, 'payment_amount', p.amount_krw,
                       'order_canceled_amount', o.canceled_amount_krw,
                       'payment_canceled_amount', p.cancel_amount_krw) AS input_snapshot
            FROM bank_interface_db.interface_platform_order o
            LEFT JOIN bank_interface_db.interface_pg_payment p
              ON p.pg_id = o.pg_id AND p.payment_id = o.pg_payment_id
            WHERE o.order_record_id > ?
            ORDER BY o.order_record_id LIMIT ?
            """, (rs, index) -> new Trade(
                rs.getLong("order_record_id"), rs.getObject("payment_record_id", Long.class),
                rs.getString("platform_id"), rs.getString("order_id"),
                rs.getString("expected_payment_id"), rs.getString("payment_platform_id"),
                rs.getString("payment_order_id"), rs.getString("order_currency"),
                rs.getString("payment_currency"), rs.getString("order_status"),
                rs.getString("payment_status"), rs.getString("cancel_status"),
                rs.getBigDecimal("order_amount_krw"), rs.getBigDecimal("amount_krw"),
                rs.getBigDecimal("canceled_amount_krw"), rs.getBigDecimal("cancel_amount_krw"),
                duplicatePaymentOrders.contains(rs.getLong("order_record_id")) ? 2 : 1, rs.getString("input_snapshot")),
            orderRecordId, limit);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 페이지의 주문들을 두 SQL로 일괄 저장하고 선형 문자열 조립으로 대량 처리 비용을 줄입니다.
     */
    public void saveAll(List<ReconciledTrade> rows) {
        if (rows.isEmpty()) {
            return;
        }
        String values = String.join(", ", Collections.nCopies(rows.size(), "(?, NULL, 'PENDING', ?, UTC_TIMESTAMP(3))"));
        List<Object> insertArgs = new ArrayList<>(rows.size() * 2);
        for (ReconciledTrade row : rows) {
            insertArgs.add(row.trade().orderRecordId());
            insertArgs.add(row.trade().inputSnapshot());
        }
        bank.update("""
            INSERT INTO bank_settlement_db.trade_reconciliations
              (platform_order_id, pg_payment_id, trade_status, input_snapshot, checked_at)
            VALUES
            """ + values + " ON DUPLICATE KEY UPDATE platform_order_id = platform_order_id", insertArgs.toArray());

        String first = "SELECT ? AS order_record_id, ? AS payment_record_id, ? AS trade_status, ? AS trade_reason, "
            + "? AS expected_amount, ? AS approved_amount, ? AS expected_canceled, ? AS pg_canceled, ? AS snapshot";
        String next = "SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?";
        String source = first + IntStream.range(1, rows.size())
            .mapToObj(index -> " UNION ALL " + next).collect(Collectors.joining());
        List<Object> updateArgs = new ArrayList<>(rows.size() * 9);
        for (ReconciledTrade row : rows) {
            Trade trade = row.trade();
            Collections.addAll(updateArgs, trade.orderRecordId(), row.paymentRecordId(), row.status(), row.reason(),
                trade.orderAmount(), trade.paymentAmount(), trade.orderCanceledAmount(),
                trade.paymentCanceledAmount(), trade.inputSnapshot());
        }
        bank.update("""
            UPDATE bank_settlement_db.trade_reconciliations tr
            JOIN (
            """ + source + """
            ) batch ON batch.order_record_id = tr.platform_order_id
            SET tr.pg_payment_id = batch.payment_record_id,
                tr.trade_status = batch.trade_status, tr.trade_reason = batch.trade_reason,
                tr.platform_pg_expected_amount = batch.expected_amount,
                tr.pg_approved_amount = batch.approved_amount,
                tr.platform_pg_cancelled_amount = batch.expected_canceled,
                tr.pg_cancelled_amount = batch.pg_canceled,
                tr.input_snapshot = batch.snapshot, tr.checked_at = UTC_TIMESTAMP(3)
            """, updateArgs.toArray());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 참조하는 주문이 없는 PG 결제 수를 별도로 집계합니다.
     */
    public long countOrphanPayments() {
        Long count = bank.queryForObject("""
            SELECT COUNT(*) FROM bank_interface_db.interface_pg_payment p
            LEFT JOIN bank_interface_db.interface_platform_order o
              ON o.pg_id = p.pg_id AND o.pg_payment_id = p.payment_id
            WHERE o.order_record_id IS NULL
            """, Long.class);
        return count == null ? 0 : count;
    }
}
