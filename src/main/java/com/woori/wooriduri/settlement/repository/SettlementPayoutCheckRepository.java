/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 검사 근거를 묶음 잠금 조회하고 중복 없이 검사 결과를 일괄 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementPayoutCheckRepository {
    private final JdbcTemplate bank;
    public SettlementPayoutCheckRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) { this.bank = bank; }

    public record Facts(long id, long platformId, long sellerId, LocalDate payoutDate,
            BigDecimal sellerAmount, BigDecimal platformAmount, BigDecimal baseAmount,
            Long paymentId, Long depositId, boolean approved, boolean due, boolean tradeClear,
            boolean canceled, boolean held, boolean orderCompleted, boolean recipientValid,
            boolean sourceAccountValid, boolean depositMatched, boolean paymentLinked,
            boolean reconciliationMismatch, boolean duplicate, BigDecimal allocated,
            BigDecimal depositAvailable, BigDecimal accountAvailable) {}

    public List<Long> findAfter(long after) {
        return bank.queryForList("""
            SELECT i.seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items i
            WHERE i.seller_settlement_item_id>? AND (i.approval_status='APPROVED'
                OR EXISTS (SELECT 1 FROM bank_settlement_db.payout_checks pc
                           WHERE pc.seller_settlement_item_id=i.seller_settlement_item_id))
            ORDER BY i.seller_settlement_item_id LIMIT
            """ + SettlementBatch.SIZE,Long.class,after);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지정한 UTC 기준 시각으로 단일 항목의 지급 검증 근거를 잠금 조회합니다.
     */
    public Optional<Facts> findLocked(long id, LocalDateTime asOf) {
        return findAllLocked(List.of(id),asOf).stream().findFirst();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 선택한 UTC 기준 시각으로 지급일을 판단하며 최대 백 건의 근거를 잠금 조회합니다.
     */
    public List<Facts> findAllLocked(List<Long> ids, LocalDateTime asOf) {
        if (ids.isEmpty()) return List.of();
        var parameters=new java.util.ArrayList<Object>();
        java.util.Collections.addAll(parameters,asOf,asOf);
        parameters.addAll(ids);
        return bank.query("""
            SELECT i.seller_settlement_item_id,r.platform_id,i.merchant_id,
              COALESCE(i.scheduled_payout_date,pc.scheduled_payout_date) AS payout_date,
              COALESCE(i.seller_settlement_amount,pc.seller_planned_payout_amount) AS seller_settlement_amount,
              i.platform_payout_amount,i.settlement_base_amount,
              p.payment_record_id,p.deposit_id,
              i.approval_status='APPROVED' AND i.approved_at<=UTC_TIMESTAMP(3)
                AND i.eligibility_status='ELIGIBLE' AND i.calculation_status='CALCULATED' AS approved,
              i.scheduled_at<=?
                AND i.scheduled_payout_date<=DATE(TIMESTAMPADD(HOUR,9,?)) AS due,
              tr.trade_status='MATCHED' AND o.currency='KRW' AND p.currency='KRW'
                AND o.pg_id=p.pg_id AND o.pg_payment_id=p.payment_id
                AND o.platform_id=p.platform_id AND o.order_id=p.order_id
                AND pl.platform_code=o.platform_id AND m.merchant_code=o.merchant_id AND m.platform_id=pl.platform_id
                AND o.order_amount_krw=p.amount_krw AND o.order_amount_krw=i.settlement_base_amount
                AND p.payment_status='APPROVED' AND p.pg_fee_krw=0
                AND o.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot,'$.order_revision')) AS UNSIGNED)
                AND p.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot,'$.payment_revision')) AS UNSIGNED)
                AND o.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.order_revision')) AS UNSIGNED)
                AND p.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.payment_revision')) AS UNSIGNED)
                AND i.seller_discount_burden_amount=0 AND i.seller_pg_fee_burden_amount=0
                AND i.platform_payout_amount=i.platform_fee_amount AS trade_clear,
              i.approval_status='CANCELED' OR o.order_status='CANCELED' OR o.cancel_status='CONFIRMED'
                OR o.canceled_amount_krw>0 OR p.payment_status='CANCELED' OR p.cancel_amount_krw>0
                OR rf.status IN ('BANK_RETURNED','COMPLETED') OR cr.status='SUCCEEDED' AS canceled,
              o.hold_status<>'CLEAR' OR o.cancel_status NOT IN ('NONE','REJECTED')
                OR rf.status IN ('REQUESTED','HELD','APPROVED') OR cr.status='PENDING' AS held,
              o.order_status='COMPLETED' AS order_completed,
              pl.status='ACTIVE' AND m.status='ACTIVE' AND m.platform_id=pl.platform_id
                AND sm.owner_type='MERCHANT' AND sm.merchant_id=m.merchant_id
                AND sm.status='ACTIVE' AND sm.is_verified=1 AND cm.status='ACTIVE'
                AND cm.owner_type='MERCHANT' AND sm.core_account_id=cm.account_id
                AND (d.account_id IS NULL OR cm.account_id<>d.account_id)
                AND (i.platform_payout_amount=0 OR (sp.owner_type='PLATFORM' AND sp.platform_id=pl.platform_id
                    AND sp.status='ACTIVE' AND sp.is_verified=1 AND cp.status='ACTIVE'
                    AND cp.owner_type='PLATFORM' AND sp.core_account_id=cp.account_id
                    AND (d.account_id IS NULL OR cp.account_id<>d.account_id))) AS recipient_valid,
              f.owner_type='FUND' AND f.status='ACTIVE' AS source_valid,
              d.deposit_status='SUCCEEDED' AND d.reconciliation_status='MATCHED'
                AND dr.deposit_status='MATCHED' AND dr.core_posted_amount=d.amount
                AND dr.verified_bank_deposit_amount=d.amount AND dr.statement_pg_payout_amount=d.amount
                AND b.currency='KRW' AND b.pg_id=d.pg_id AND b.batch_id=d.external_deposit_id
                AND b.message_id=d.manifest_message_id AND b.declared_amount=d.amount AS deposit_matched,
              p.deposit_id=d.deposit_id AND p.allocated_amount=p.amount_krw
                AND p.pg_id=d.pg_id AND b.platform_code=p.platform_id AND b.mid=p.pg_merchant_id
                AND pr.payment_record_id=p.payment_record_id AND pr.status='MATCHED'
                AND pr.statement_pg_settlement_amount=p.allocated_amount AND bi.statement_amount=p.allocated_amount
                AND pr.calculated_pg_expected_amount=p.allocated_amount
                AND pr.calculated_pg_fee_amount=0 AND pr.statement_pg_fee_amount=0 AND bi.statement_fee=0 AS payment_linked,
              d.reconciliation_status='MISMATCH' OR dr.deposit_status='MISMATCHED'
                OR pr.status IN ('MISMATCHED','HELD') AS reconciliation_mismatch,
              EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction pi
                      WHERE pi.seller_settlement_item_id=i.seller_settlement_item_id FOR UPDATE) AS duplicate_found,
              p.allocated_amount,d.amount-d.reserved_amount-d.paid_amount-d.returned_amount AS deposit_available,
              f.balance-f.held_balance AS account_available
            FROM bank_settlement_db.seller_settlement_items i
            JOIN bank_settlement_db.settlement_request r ON r.request_id=i.request_id
            JOIN bank_settlement_db.platform pl ON pl.platform_id=r.platform_id
            JOIN bank_settlement_db.merchant m ON m.merchant_id=i.merchant_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id=i.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id=tr.platform_order_id
            LEFT JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id=tr.pg_payment_id
            LEFT JOIN bank_core_db.core_deposit d ON d.deposit_id=p.deposit_id
            LEFT JOIN bank_core_db.core_account f ON f.account_id=d.account_id
            LEFT JOIN bank_settlement_db.settlement_account sm ON sm.account_id=m.settlement_account_id
            LEFT JOIN bank_core_db.core_account cm ON cm.account_id=sm.core_account_id
            LEFT JOIN bank_settlement_db.settlement_account sp ON sp.account_id=pl.settlement_account_id
            LEFT JOIN bank_core_db.core_account cp ON cp.account_id=sp.core_account_id
            LEFT JOIN bank_settlement_db.pg_deposit_reconciliations dr ON dr.deposit_id=d.deposit_id
            LEFT JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id=dr.batch_record_id
            LEFT JOIN bank_interface_db.interface_pg_batch_item bi ON bi.batch_record_id=b.batch_record_id AND bi.payment_id=p.payment_id
            LEFT JOIN bank_settlement_db.pg_settlement_reconciliations pr ON pr.batch_item_id=bi.batch_item_id
            LEFT JOIN bank_settlement_db.settlement_refund rf ON rf.payment_record_id=p.payment_record_id
            LEFT JOIN bank_core_db.core_refund cr ON cr.payment_record_id=p.payment_record_id
            LEFT JOIN bank_settlement_db.payout_checks pc ON pc.seller_settlement_item_id=i.seller_settlement_item_id
            WHERE i.seller_settlement_item_id IN (%s) ORDER BY i.seller_settlement_item_id FOR UPDATE
            """.formatted(SettlementBatch.placeholders(ids)),(rs,n)->new Facts(rs.getLong("seller_settlement_item_id"),rs.getLong("platform_id"),
                rs.getLong("merchant_id"),rs.getObject("payout_date",LocalDate.class),
                rs.getBigDecimal("seller_settlement_amount"),rs.getBigDecimal("platform_payout_amount"),
                rs.getBigDecimal("settlement_base_amount"),rs.getObject("payment_record_id",Long.class),
                rs.getObject("deposit_id",Long.class),rs.getBoolean("approved"),rs.getBoolean("due"),
                rs.getBoolean("trade_clear"),rs.getBoolean("canceled"),rs.getBoolean("held"),rs.getBoolean("order_completed"),
                rs.getBoolean("recipient_valid"),rs.getBoolean("source_valid"),rs.getBoolean("deposit_matched"),
                rs.getBoolean("payment_linked"),rs.getBoolean("reconciliation_mismatch"),rs.getBoolean("duplicate_found"),
                rs.getBigDecimal("allocated_amount"),rs.getBigDecimal("deposit_available"),rs.getBigDecimal("account_available")),parameters.toArray());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 항목별 유일키로 검사 결과를 갱신하고 잔액·예약·지급 지시를 변경하지 않습니다.
     */
    public record Update(Facts facts, String status, String fund, String seller, String duplicate, String hold, BigDecimal available, String reasons, String snapshot, LocalDateTime now) {}

    public void save(Facts f, String status, String fund, String seller, String duplicate, String hold,
            BigDecimal available, String reasons, String snapshot, LocalDateTime now) {
        saveAll(List.of(new Update(f,status,fund,seller,duplicate,hold,available,reasons,snapshot,now)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지급 검사의 유일키를 유지하며 최대 백 건을 다중 행 INSERT로 생성·갱신합니다.
     */
    public void saveAll(List<Update> rows) {
        if (rows.isEmpty()) return;
        if (rows.size()>SettlementBatch.SIZE) throw new IllegalArgumentException("정산 묶음 크기 오류");
        var values = new java.util.ArrayList<Object>();
        for (var row : rows) {
            var f=row.facts();
            java.util.Collections.addAll(values,f.platformId(),f.sellerId(),f.payoutDate(),f.sellerAmount(),
                row.available(),row.fund(),row.seller(),row.duplicate(),row.hold(),row.status(),
                row.reasons(),row.snapshot(),row.now(),f.id());
        }
        bank.update("""
            INSERT INTO bank_settlement_db.payout_checks
              (platform_id,seller_id,scheduled_payout_date,seller_planned_payout_amount,available_pg_fund_amount,
               fund_check_status,seller_check_status,duplicate_check_status,hold_check_status,payout_status,
               reason_codes,reason_detail,input_snapshot,checked_at,seller_settlement_item_id)
            VALUES %s
            ON DUPLICATE KEY UPDATE scheduled_payout_date=VALUES(scheduled_payout_date),
              seller_planned_payout_amount=VALUES(seller_planned_payout_amount),available_pg_fund_amount=VALUES(available_pg_fund_amount),
              fund_check_status=VALUES(fund_check_status),seller_check_status=VALUES(seller_check_status),
              duplicate_check_status=VALUES(duplicate_check_status),hold_check_status=VALUES(hold_check_status),
              payout_status=VALUES(payout_status),reason_codes=VALUES(reason_codes),reason_detail=NULL,
              input_snapshot=VALUES(input_snapshot),checked_at=VALUES(checked_at)
            """.formatted(String.join(",",java.util.Collections.nCopies(rows.size(),
                "(?,?,?,?,?,?,?,?,?,?,CAST(? AS JSON),NULL,CAST(? AS JSON),?,?)"))),values.toArray());
    }
}
