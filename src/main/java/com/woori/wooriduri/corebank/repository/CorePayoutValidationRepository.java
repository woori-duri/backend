/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 은행 DB에 저장된 지급 지시와 지급 직전에 확인할 근거를 읽고 지정한 날짜 이후의 지급을 막습니다.
 */
/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 직전 원천 금액·버전과 승인·PG 대사 근거를 재검증하여 변경된 거래의 이체를 차단합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CorePayoutValidationRepository {
    private final JdbcTemplate bankJdbc;
    /** 정산계가 호출하는 지급에도 적용되도록 실행 중인 스레드에 둔다. 없으면 실제 시각으로 검사한다. */
    private final ThreadLocal<LocalDateTime> payoutAsOf = new ThreadLocal<>();

    public CorePayoutValidationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc) {
        this.bankJdbc = bankJdbc;
    }

    // 내부 검사에만 사용하는 DB 조회 결과다. 계좌번호나 토큰은 가져오지 않는다.
    public record PayoutFacts(
        long payoutId, long depositId, long orderRecordId, Long paymentRecordId, long fromAccountId, long toAccountId,
        BigDecimal amount, BigDecimal instructionReserved, String existingTransferStatus, String instructionStatus,
        boolean approved, boolean due, boolean orderAndPaymentClear, boolean recipientValid,
        boolean depositMatched, boolean paymentLinked, BigDecimal depositAvailable, BigDecimal accountAvailable, BigDecimal depositReserved, BigDecimal accountHeld
    ) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 작업 중에만 지정한 UTC 시각으로 지급 예정일을 검사하고 끝나면 실제 시각으로 되돌립니다.
     */
    public <T> T withPayoutAsOf(LocalDateTime asOf, Supplier<T> action) {
        payoutAsOf.set(asOf);
        try {
            return action.get();
        } finally {
            payoutAsOf.remove();
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지시 번호를 기준으로 승인·주문·계좌·대사·재원 정보를 조회합니다.
     */
    public Optional<PayoutFacts> findByPayoutId(long payoutId) {
        return readFacts(payoutId, false);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약 트랜잭션 안에서 승인·주문·결제·대사 등 근거 행의 최신 값을 잠그고 읽습니다.
     */
    public Optional<PayoutFacts> findLockedByPayoutId(long payoutId) {
        return readFacts(payoutId, true);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠긴 최신 거래를 승인·대사 스냅샷 및 명세 금액과 비교해 예약·이체·재시도 조건을 반환합니다.
     */
    private Optional<PayoutFacts> readFacts(long payoutId, boolean lock) {
        // 금액과 수취 계좌는 저장된 지시에서만 읽는다. 요청자가 바꿀 수 없다.
        LocalDateTime asOf = payoutAsOf.get();
        // 이체·결제·대사 결과가 아직 없을 수도 있어 LEFT JOIN으로 지급 지시 자체는 남겨 읽는다.
        return bankJdbc.query("""
            SELECT i.payout_id, i.deposit_id, o.order_record_id, p.payment_record_id, i.from_account_id, i.to_account_id,
                   i.amount, i.reserved_amount AS instruction_reserved, t.status AS transfer_status, i.status AS instruction_status,
                   s.approval_status = 'APPROVED' AND s.approved_at <= UTC_TIMESTAMP(3)
                       AND s.eligibility_status='ELIGIBLE' AND s.calculation_status='CALCULATED'
                       AND i.amount = CASE i.recipient_type
                           WHEN 'MERCHANT' THEN s.seller_settlement_amount ELSE s.platform_payout_amount END AS approved,
                   i.scheduled_at <= COALESCE(?, UTC_TIMESTAMP(3)) AND s.scheduled_at <= COALESCE(?, UTC_TIMESTAMP(3))
                       AND s.scheduled_payout_date <= DATE(TIMESTAMPADD(HOUR, 9, COALESCE(?, UTC_TIMESTAMP(3)))) AS due,
                   tr.trade_status = 'MATCHED' AND o.order_status = 'COMPLETED' AND o.hold_status = 'CLEAR'
                       AND o.cancel_status IN ('NONE', 'REJECTED') AND o.canceled_amount_krw = 0
                       AND o.currency = 'KRW' AND p.currency = 'KRW'
                       AND p.payment_status = 'APPROVED' AND p.cancel_amount_krw = 0 AND p.pg_fee_krw = 0
                       AND o.order_amount_krw=p.amount_krw AND p.amount_krw=s.settlement_base_amount
                       AND s.seller_settlement_amount+s.platform_payout_amount=s.settlement_base_amount
                       AND s.platform_payout_amount=s.platform_fee_amount
                       AND s.seller_discount_burden_amount=0 AND s.seller_pg_fee_burden_amount=0
                       AND o.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot,'$.order_revision')) AS UNSIGNED)
                       AND p.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(tr.input_snapshot,'$.payment_revision')) AS UNSIGNED)
                       AND o.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(s.input_snapshot,'$.order_revision')) AS UNSIGNED)
                       AND p.source_revision=CAST(JSON_UNQUOTE(JSON_EXTRACT(s.input_snapshot,'$.payment_revision')) AS UNSIGNED)
                       AND (rf.refund_id IS NULL OR rf.status = 'REJECTED') AS order_and_payment_clear,
                   f.owner_type = 'FUND' AND f.status = 'ACTIVE' AND i.from_account_id = d.account_id
                       AND i.from_account_id <> i.to_account_id AND a.status = 'ACTIVE'
                       AND a.owner_type = i.recipient_type AND sa.owner_type = i.recipient_type
                       AND sa.status = 'ACTIVE' AND sa.is_verified = 1 AND sa.core_account_id = i.to_account_id
                       AND CASE i.recipient_type
                           WHEN 'MERCHANT' THEN m.settlement_account_id = sa.account_id
                               AND m.status = 'ACTIVE' AND m.platform_id = platform.platform_id
                               -- 대외계 주문의 merchant_id에는 플랫폼 원천의 merchant_code가 저장된다.
                               AND m.merchant_code = o.merchant_id AND sa.merchant_id = m.merchant_id
                           ELSE platform.settlement_account_id = sa.account_id AND sa.platform_id = platform.platform_id
                       END AND platform.status = 'ACTIVE' AND platform.platform_code = o.platform_id AS recipient_valid,
                   d.deposit_status = 'SUCCEEDED' AND d.reconciliation_status = 'MATCHED'
                       AND dr.deposit_status = 'MATCHED' AND dr.core_posted_amount = d.amount
                       AND dr.verified_bank_deposit_amount=d.amount AND dr.statement_pg_payout_amount=d.amount
                       AND b.currency = 'KRW' AND b.pg_id = d.pg_id AND b.batch_id = d.external_deposit_id
                       AND b.message_id = d.manifest_message_id AND b.declared_amount = d.amount AS deposit_matched,
                   p.deposit_id = d.deposit_id AND p.allocated_amount=p.amount_krw
                       AND p.pg_id = d.pg_id AND p.pg_id = o.pg_id AND p.payment_id = o.pg_payment_id
                       AND p.platform_id = o.platform_id AND p.order_id = o.order_id
                       AND b.platform_code = p.platform_id AND b.mid = p.pg_merchant_id
                       AND pr.payment_record_id = p.payment_record_id AND pr.status = 'MATCHED'
                       AND pr.statement_pg_settlement_amount = p.allocated_amount
                       AND bi.statement_amount=p.allocated_amount AND pr.calculated_pg_expected_amount=p.allocated_amount
                       AND bi.statement_fee=0 AND pr.calculated_pg_fee_amount=0 AND pr.statement_pg_fee_amount=0 AS payment_linked,
                   d.amount - d.reserved_amount - d.paid_amount - d.returned_amount AS deposit_available,
                   f.balance - f.held_balance AS account_available,
                   d.reserved_amount AS deposit_reserved, f.held_balance AS account_held
            FROM bank_settlement_db.settlement_payout_instruction i
            JOIN bank_settlement_db.seller_settlement_items s ON s.seller_settlement_item_id = i.seller_settlement_item_id
            JOIN bank_settlement_db.settlement_request sr ON sr.request_id = s.request_id
            JOIN bank_settlement_db.platform platform ON platform.platform_id = sr.platform_id
            LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id = s.merchant_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = s.trade_reconciliation_id
            JOIN bank_interface_db.interface_platform_order o ON o.order_record_id = tr.platform_order_id
            LEFT JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id = tr.pg_payment_id
            JOIN bank_core_db.core_deposit d ON d.deposit_id = i.deposit_id
            JOIN bank_core_db.core_account f ON f.account_id = i.from_account_id
            JOIN bank_core_db.core_account a ON a.account_id = i.to_account_id
            JOIN bank_settlement_db.settlement_account sa ON sa.account_id = i.settlement_account_id
            LEFT JOIN bank_core_db.core_transfer t ON t.payout_id = i.payout_id
            LEFT JOIN bank_settlement_db.pg_deposit_reconciliations dr ON dr.deposit_id = d.deposit_id
            LEFT JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id = dr.batch_record_id
            LEFT JOIN bank_interface_db.interface_pg_batch_item bi
                ON bi.batch_record_id = b.batch_record_id AND bi.payment_id = p.payment_id
            LEFT JOIN bank_settlement_db.pg_settlement_reconciliations pr ON pr.batch_item_id = bi.batch_item_id
            LEFT JOIN bank_settlement_db.settlement_refund rf ON rf.payment_record_id = p.payment_record_id
            WHERE i.payout_id = ?
            """ + (lock ? " FOR UPDATE" : ""), (row, index) -> new PayoutFacts(
                row.getLong("payout_id"), row.getLong("deposit_id"), row.getLong("order_record_id"), row.getObject("payment_record_id", Long.class),
                row.getLong("from_account_id"), row.getLong("to_account_id"), row.getBigDecimal("amount"), row.getBigDecimal("instruction_reserved"),
                row.getString("transfer_status"), row.getString("instruction_status"),
                row.getBoolean("approved"), row.getBoolean("due"), row.getBoolean("order_and_payment_clear"),
                row.getBoolean("recipient_valid"), row.getBoolean("deposit_matched"), row.getBoolean("payment_linked"),
                row.getBigDecimal("deposit_available"), row.getBigDecimal("account_available"),
                row.getBigDecimal("deposit_reserved"), row.getBigDecimal("account_held")), asOf, asOf, asOf, payoutId).stream().findFirst();
    }
}
