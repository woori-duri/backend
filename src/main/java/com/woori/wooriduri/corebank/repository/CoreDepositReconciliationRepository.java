/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 정산계 대사 트랜잭션에서 입금을 잠그고 확정된 대사 상태를 저장합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CoreDepositReconciliationRepository {
    private final JdbcTemplate bank;
    public CoreDepositReconciliationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) { this.bank=bank; }
    public record Deposit(long id, long accountId, BigDecimal amount, String status, String reconciliation,
                          Long manifestId, BigDecimal used) {}
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 같은 PG·배치의 실제 입금을 모두 잠금 조회하여 중복 여부를 확인합니다.
     */
    public List<Deposit> lock(String pgId, String batchId) {
        return bank.query("""
            SELECT deposit_id,account_id,amount,deposit_status,reconciliation_status,manifest_message_id,
                   reserved_amount+paid_amount+returned_amount AS used
            FROM bank_core_db.core_deposit WHERE pg_id=? AND external_deposit_id=?
            ORDER BY deposit_id FOR UPDATE
            """,(rs,n)->new Deposit(rs.getLong("deposit_id"),rs.getLong("account_id"),rs.getBigDecimal("amount"),
                rs.getString("deposit_status"),rs.getString("reconciliation_status"),
                rs.getObject("manifest_message_id",Long.class),rs.getBigDecimal("used")),pgId,batchId);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미사용 대기 입금만 명세에 연결하고 대사 결과를 확정합니다.
     */
    public void complete(long id, long manifestId, boolean matched) {
        int count=bank.update("""
            UPDATE bank_core_db.core_deposit SET manifest_message_id=?,reconciliation_status=?
            WHERE deposit_id=? AND deposit_status='SUCCEEDED' AND reconciliation_status='PENDING'
              AND reserved_amount=0 AND paid_amount=0 AND returned_amount=0
            """,manifestId,matched?"MATCHED":"MISMATCH",id);
        if (count!=1) throw new IllegalStateException("입금 대사 상태가 변경되어 처리를 중단했습니다.");
    }
}
