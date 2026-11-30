/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 지급과 반환이 공유할 주문·입금 잠금과 재원 예약 저장을 담당합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CorePayoutReservationRepository {
    private final JdbcTemplate bankJdbc;

    public CorePayoutReservationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc) {
        this.bankJdbc = bankJdbc;
    }

    public record LockTargets(long orderRecordId, long depositId, long fromAccountId, long toAccountId) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시에서 잠글 주문·입금·계좌의 번호를 찾습니다.
     */
    public Optional<LockTargets> findLockTargets(long payoutId) {
        // 이 SELECT는 잠금 순서를 정하기 위한 것이다. 금액과 상태는 잠금 후 별도로 검사한다.
        return bankJdbc.query("""
            SELECT tr.platform_order_id, i.deposit_id, i.from_account_id, i.to_account_id
            FROM bank_settlement_db.settlement_payout_instruction i
            JOIN bank_settlement_db.seller_settlement_items s ON s.seller_settlement_item_id = i.seller_settlement_item_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = s.trade_reconciliation_id
            WHERE i.payout_id = ?
            """, (row, index) -> new LockTargets(row.getLong("platform_order_id"), row.getLong("deposit_id"),
                row.getLong("from_account_id"), row.getLong("to_account_id")), payoutId).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 같은 주문의 후속 지급과 반환이 한 번에 하나씩 처리되도록 주문 행을 잠급니다.
     */
    public boolean lockOrder(long orderRecordId) {
        return !bankJdbc.queryForList("""
            SELECT order_record_id FROM bank_interface_db.interface_platform_order
            WHERE order_record_id = ? FOR UPDATE
            """, Long.class, orderRecordId).isEmpty();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 합산 입금의 전체 재원을 공유하는 지급 요청을 직렬화합니다.
     */
    public boolean lockDeposit(long depositId) {
        return !bankJdbc.queryForList("""
            SELECT deposit_id FROM bank_core_db.core_deposit WHERE deposit_id = ? FOR UPDATE
            """, Long.class, depositId).isEmpty();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시의 예약 상태와 예약 금액을 저장합니다.
     */
    public boolean markInstructionReserved(long payoutId, BigDecimal amount) {
        // 예약 전 상태와 금액이 확인한 값일 때만 해당 지시를 바꾼다.
        return bankJdbc.update("""
            UPDATE bank_settlement_db.settlement_payout_instruction
            SET status = 'RESERVED', reserved_amount = ?
            WHERE payout_id = ? AND status = 'SCHEDULED' AND reserved_amount = 0 AND amount = ?
            """, amount, payoutId, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 합산 입금에서 이 지급에 확보한 금액을 예약 누적액에 더합니다.
     */
    public boolean addDepositReservation(long depositId, BigDecimal amount) {
        return bankJdbc.update("""
            UPDATE bank_core_db.core_deposit SET reserved_amount = reserved_amount + ?
            WHERE deposit_id = ? AND deposit_status = 'SUCCEEDED' AND reconciliation_status = 'MATCHED'
                AND amount - reserved_amount - paid_amount - returned_amount >= ?
            """, amount, depositId, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 출금 계좌에서 예약액만 늘리고 전체 잔액은 그대로 둡니다.
     */
    public boolean addAccountHold(long accountId, BigDecimal amount) {
        // held_balance는 이 계좌 잔액 중 이미 쓰기로 정해 둔 금액이다.
        return bankJdbc.update("""
            UPDATE bank_core_db.core_account SET held_balance = held_balance + ?, updated_at = UTC_TIMESTAMP(3)
            WHERE account_id = ? AND owner_type = 'FUND' AND status = 'ACTIVE' AND balance - held_balance >= ?
            """, amount, accountId, amount) == 1;
    }
}
