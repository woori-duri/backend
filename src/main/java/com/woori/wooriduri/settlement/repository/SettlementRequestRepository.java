/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 정산 대상을 생성하고 계약 미확인 보류 건에 단일 승인 계약을 안전하게 재연결합니다.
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
        LEFT JOIN bank_settlement_db.merchant merchant
          ON merchant.platform_id = pl.platform_id AND merchant.merchant_code = o.merchant_id
        LEFT JOIN (
          SELECT platform_id, merchant_id, COUNT(*) AS approved_count,
                 CASE WHEN COUNT(*) = 1 THEN MAX(contract_id) END AS contract_id,
                 CASE WHEN COUNT(*) = 1 THEN MAX(contract_version) END AS contract_version
          FROM bank_settlement_db.platform_merchant_contract
          WHERE status = 'APPROVED'
          GROUP BY platform_id, merchant_id
        ) contract ON contract.platform_id = pl.platform_id AND contract.merchant_id = merchant.merchant_id
        LEFT JOIN bank_settlement_db.seller_settlement_items item
          ON item.trade_reconciliation_id = tr.trade_reconciliation_id
        LEFT JOIN bank_settlement_db.settlement_refund refund
          ON refund.payment_record_id = pay.payment_record_id
        WHERE tr.trade_status = 'MATCHED'
          AND item.seller_settlement_item_id IS NULL
          AND (refund.refund_id IS NULL OR refund.status = 'REJECTED')
          AND o.order_status IN ('PAID','COMPLETED')
          AND o.hold_status = 'CLEAR' AND o.cancel_status IN ('NONE','REJECTED')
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

    // 이전 명세: public record ExistingRequest(long requestId, Long messageId, String status) {}
    public record ExistingRequest(long requestId, String status) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: message_id가 없는 현재 명세에서 기존 일일 요청을 잠그고 상태를 확인합니다.
     */
    public ExistingRequest findRequest(long platformId, String reference) {
        // 이전 매핑은 rs.getObject("message_id", Long.class)를 함께 전달했다.
        return bank.query("""
            -- 이전 명세: SELECT request_id, message_id, status
            SELECT request_id, status
            FROM bank_settlement_db.settlement_request
            WHERE platform_id = ? AND external_request_id = ? FOR UPDATE
            """, (rs, index) -> new ExistingRequest(rs.getLong("request_id"), rs.getString("status")),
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
     * 날짜: 2026-12-03
     * 기능: 생성 시 단일 승인 계약을 연결하고 계약이 없거나 중복이면 사유와 함께 보류합니다.
     */
    public int insertPendingItems(long platformId, long requestId) {
        return bank.update("""
            INSERT INTO bank_settlement_db.seller_settlement_items
                (trade_reconciliation_id, contract_id, merchant_id, eligibility_status, eligibility_reason,
                 calculation_status, calculation_reason, input_snapshot, checked_at, request_id, platform_fee_amount)
            -- 이전 명세는 platform_fee_amount가 NULL 허용이어서 이 컬럼을 생략했다.
            -- 이전 생성값: SELECT tr.trade_reconciliation_id, 'PENDING', 'PENDING', ...
            SELECT tr.trade_reconciliation_id, contract.contract_id, merchant.merchant_id,
                   CASE WHEN contract.contract_id IS NOT NULL THEN 'PENDING' ELSE 'HELD' END,
                   CASE WHEN merchant.merchant_id IS NULL THEN 'MERCHANT_NOT_REGISTERED: 입점사 미확인'
                        WHEN contract.approved_count IS NULL THEN 'APPROVED_CONTRACT_NOT_FOUND: 승인 계약 미확인'
                        WHEN contract.approved_count > 1 THEN 'APPROVED_CONTRACT_AMBIGUOUS: 승인 계약 중복'
                        ELSE NULL END,
                   CASE WHEN contract.contract_id IS NOT NULL THEN 'PENDING' ELSE 'BLOCKED' END,
                   CASE WHEN contract.contract_id IS NULL THEN '승인 계약을 확정할 수 없어 계산 대기' ELSE NULL END,
                   JSON_OBJECT('trade_reconciliation_id', tr.trade_reconciliation_id,
                       'trade_checked_at', tr.checked_at, 'order_revision', o.source_revision,
                       'payment_revision', pay.source_revision,
                       'service_completed_at', o.service_completed_at,
                       'contract_id', contract.contract_id, 'contract_version', contract.contract_version,
                       'approved_contract_count', COALESCE(contract.approved_count, 0),
                       'trade_snapshot', tr.input_snapshot),
                   UTC_TIMESTAMP(3), ?, 0
            """ + CANDIDATES + " AND pl.platform_id = ?", requestId, platformId);
    }
    private static final String RECOVERABLE = CANDIDATES.replace(
        "item.seller_settlement_item_id IS NULL", """
        item.contract_id IS NULL AND item.approval_status='PENDING'
          AND item.eligibility_status='HELD' AND item.calculation_status='BLOCKED'
          AND SUBSTRING_INDEX(item.eligibility_reason,':',1) IN
            ('APPROVED_CONTRACT_NOT_FOUND','APPROVED_CONTRACT_AMBIGUOUS','MERCHANT_NOT_REGISTERED')
          AND item.settlement_base_amount IS NULL AND item.scheduled_at IS NULL
          AND merchant.status='ACTIVE'
          AND (item.merchant_id IS NULL OR item.merchant_id=merchant.merchant_id)
          AND EXISTS (SELECT 1 FROM bank_settlement_db.settlement_request r
                      WHERE r.request_id=item.request_id AND r.platform_id=pl.platform_id)
          AND o.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(item.input_snapshot,'$.order_revision')) AS UNSIGNED)
          AND pay.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(item.input_snapshot,'$.payment_revision')) AS UNSIGNED)
          AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                          WHERE pi.seller_settlement_item_id=item.seller_settlement_item_id)
        """);
    public record UnlinkedItem(long id,long merchantId,String reason) {}
    public record ApprovedContract(long id,String version,boolean valid) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 원천과 기존 스냅샷이 유효한 계약 미연결 보류 건의 플랫폼을 조회합니다.
     */
    public List<Long> findRecoveryPlatformIds() {
        return bank.queryForList("SELECT DISTINCT pl.platform_id "+RECOVERABLE+" ORDER BY pl.platform_id",Long.class);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 승인·계산·지급 전의 계약 미연결 항목만 백 건씩 잠금 재검증합니다.
     */
    public List<UnlinkedItem> lockRecoverable(long platformId,long after) {
        return bank.query("SELECT item.seller_settlement_item_id,merchant.merchant_id,item.eligibility_reason "+RECOVERABLE+
            " AND pl.platform_id=? AND item.seller_settlement_item_id>? ORDER BY item.seller_settlement_item_id LIMIT 100 FOR UPDATE",
            (rs,n)->new UnlinkedItem(rs.getLong(1),rs.getLong(2),rs.getString(3)),platformId,after);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 승인 계약 전체를 잠가 중복 승인과 심사·템플릿 근거의 유효성을 확인합니다.
     */
    public List<ApprovedContract> lockApprovedContracts(long platformId,long merchantId) {
        return bank.query("""
            SELECT c.contract_id,c.contract_version,
              c.reviewed_by IS NOT NULL AND c.reviewed_at IS NOT NULL
                AND c.reviewed_at<=UTC_TIMESTAMP(3) AND t.status='APPROVED'
                AND t.platform_id=c.platform_id AS valid
            FROM bank_settlement_db.platform_merchant_contract c
            JOIN bank_settlement_db.platform_template t ON t.platform_template_id=c.platform_template_id
            WHERE c.platform_id=? AND c.merchant_id=? AND c.status='APPROVED'
            ORDER BY c.contract_id FOR UPDATE
            """,(rs,n)->new ApprovedContract(rs.getLong(1),rs.getString(2),rs.getBoolean(3)),platformId,merchantId);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미연결 보류 항목만 계약 증거·복구 사유와 함께 심사 대기로 전환하며 원천 스냅샷을 보존합니다.
     */
    public int reconnect(UnlinkedItem item,ApprovedContract contract) {
        return bank.update("""
            UPDATE bank_settlement_db.seller_settlement_items
            SET contract_id=?,merchant_id=?,eligibility_status='PENDING',eligibility_reason=NULL,
              calculation_status='PENDING',calculation_reason=NULL,checked_at=UTC_TIMESTAMP(3),
              input_snapshot=JSON_SET(input_snapshot,'$.contract_id',?,'$.contract_version',?,
                '$.approved_contract_count',1,'$.contract_recovery',JSON_OBJECT(
                  'previous_reason',?,'linked_at',UTC_TIMESTAMP(3),'contract_id',?))
            WHERE seller_settlement_item_id=? AND contract_id IS NULL AND approval_status='PENDING'
              AND eligibility_status='HELD' AND calculation_status='BLOCKED'
              AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                              WHERE pi.seller_settlement_item_id=seller_settlement_items.seller_settlement_item_id)
            """,contract.id(),item.merchantId(),contract.id(),contract.version(),item.reason(),contract.id(),item.id());
    }

}
