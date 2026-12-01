/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 대사 완료 거래에서 정산 요청 후보를 찾고 요청과 주문별 정산 항목을 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementRequestRepository {
    private static final String CANDIDATES = """
        FROM bank_settlement_db.trade_reconciliations tr
        JOIN bank_interface_db.interface_platform_order o
          ON o.order_record_id = tr.platform_order_id
        JOIN bank_interface_db.interface_pg_payment pay
          ON pay.payment_record_id = tr.pg_payment_id
        JOIN bank_settlement_db.platform pl
          ON pl.platform_code = o.platform_id AND pl.status = 'ACTIVE'
        LEFT JOIN bank_settlement_db.seller_settlement_items item
          ON item.trade_reconciliation_id = tr.trade_reconciliation_id
        LEFT JOIN bank_settlement_db.settlement_refund refund
          ON refund.payment_record_id = pay.payment_record_id
        WHERE tr.trade_status = 'MATCHED'
          AND item.seller_settlement_item_id IS NULL
          AND refund.refund_id IS NULL
          AND o.order_status = 'COMPLETED'
          AND o.service_completed_at IS NOT NULL
          AND o.service_completed_at <= UTC_TIMESTAMP(3)
          AND o.hold_status = 'CLEAR' AND o.cancel_status = 'NONE'
          AND o.canceled_amount_krw = 0
          AND pay.payment_status = 'APPROVED' AND pay.cancel_amount_krw = 0
          AND o.pg_id = pay.pg_id AND o.pg_payment_id = pay.payment_id
          AND o.platform_id = pay.platform_id AND o.order_id = pay.order_id
          AND o.currency = 'KRW' AND pay.currency = 'KRW'
          AND o.order_amount_krw = pay.amount_krw
          AND o.source_revision = CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot, '$.order_revision')) AS UNSIGNED)
          AND pay.source_revision = CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot, '$.payment_revision')) AS UNSIGNED)
        """;

    private final JdbcTemplate bank;

    public SettlementRequestRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 아직 정산 항목이 없는 완료 거래의 플랫폼을 찾습니다.
     */
    public List<Long> findCandidatePlatformIds() {
        return bank.queryForList("SELECT DISTINCT pl.platform_id " + CANDIDATES
            + " ORDER BY pl.platform_id", Long.class);
    }

    /** 같은 플랫폼의 정산 회차 생성을 직렬화합니다. */
    public boolean lockPlatform(long platformId) {
        return !bank.queryForList("""
            SELECT platform_id FROM bank_settlement_db.platform
            WHERE platform_id = ? AND status = 'ACTIVE' FOR UPDATE
            """, Long.class, platformId).isEmpty();
    }

    public record ExistingRequest(long requestId, Long messageId, String status) {}

    /** 기존 일일 요청이 있다면 잠그고 소유자와 상태를 확인합니다. */
    public ExistingRequest findRequest(long platformId, String reference) {
        return bank.query("""
            SELECT request_id, message_id, status
            FROM bank_settlement_db.settlement_request
            WHERE platform_id = ? AND external_request_id = ? FOR UPDATE
            """, (rs, index) -> new ExistingRequest(rs.getLong("request_id"),
                rs.getObject("message_id", Long.class), rs.getString("status")),
            platformId, reference).stream().findFirst().orElse(null);
    }

    /** 정산계가 만든 일일 요청을 진행 중 상태로 저장합니다. */
    public long insertRequest(long platformId, String reference) {
        bank.update("""
            INSERT INTO bank_settlement_db.settlement_request
                (platform_id, external_request_id, received_at, status)
            VALUES (?, ?, UTC_TIMESTAMP(3), 'PROCESSING')
            """, platformId, reference);
        return bank.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 최신 주문·결제와 대사 근거가 일치하는 거래만 요청에 연결하고 심사 대기로 둡니다.
     */
    public int insertPendingItems(long platformId, long requestId) {
        return bank.update("""
            INSERT INTO bank_settlement_db.seller_settlement_items
                (trade_reconciliation_id, eligibility_status, calculation_status,
                 input_snapshot, checked_at, request_id)
            SELECT tr.trade_reconciliation_id, 'PENDING', 'PENDING',
                   JSON_OBJECT('trade_reconciliation_id', tr.trade_reconciliation_id,
                       'trade_checked_at', tr.checked_at, 'order_revision', o.source_revision,
                       'payment_revision', pay.source_revision,
                       'service_completed_at', o.service_completed_at,
                       'trade_snapshot', tr.input_snapshot),
                   UTC_TIMESTAMP(3), ?
            """ + CANDIDATES + " AND pl.platform_id = ?", requestId, platformId);
    }
}
