/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: PG 명세와 결제를 잠금 조회하고 대사 증거와 결제별 재원 연결을 원자적으로 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PgFundingReconciliationRepository {
    private final JdbcTemplate bank;
    public PgFundingReconciliationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) { this.bank=bank; }
    public record Batch(long id,long messageId,String pgId,String batchId,String platform,String mid,
                        String currency,int count,BigDecimal amount,Long fundId,boolean applied) {}
    public record Item(long id,String paymentId,BigDecimal amount,BigDecimal fee) {}
    public record Payment(long id,String platform,String mid,String currency,BigDecimal amount,BigDecimal fee,
                          String status,Long depositId,BigDecimal allocated) {}
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 완료·불일치를 제외한 재시도 가능한 명세를 페이지 단위로 조회합니다.
     */
    public List<Long> findAfter(long after) {
        return bank.queryForList("""
            SELECT b.batch_record_id FROM bank_interface_db.interface_pg_batch b
            LEFT JOIN bank_settlement_db.pg_deposit_reconciliations r ON r.batch_record_id=b.batch_record_id
            WHERE b.batch_record_id>? AND (r.deposit_status IS NULL OR r.deposit_status IN ('PENDING','WAITING_DEPOSIT','WAITING_CORE'))
            ORDER BY b.batch_record_id LIMIT 100
            """,Long.class,after);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 명세 원문과 플랫폼·PG·MID 재원 등록을 잠그고 중복 등록을 거절합니다.
     */
    public Batch lockBatch(long id) {
        return bank.query("""
            SELECT b.*,m.status AS message_status,ip.fund_account_id
            FROM bank_interface_db.interface_pg_batch b
            JOIN bank_interface_db.interface_message m ON m.message_id=b.message_id
            LEFT JOIN bank_settlement_db.platform pl ON pl.platform_code=b.platform_code
            LEFT JOIN bank_interface_db.interface_platform ip ON ip.platform_id=pl.platform_id
                AND ip.pg_id=b.pg_id AND ip.pg_merchant_id=b.mid
            WHERE b.batch_record_id=? FOR UPDATE
            """,(rs,n)->new Batch(rs.getLong("batch_record_id"),rs.getLong("message_id"),rs.getString("pg_id"),
                rs.getString("batch_id"),rs.getString("platform_code"),rs.getString("mid"),rs.getString("currency"),
                rs.getInt("declared_count"),rs.getBigDecimal("declared_amount"),rs.getObject("fund_account_id",Long.class),
                "APPLIED".equals(rs.getString("message_status"))),id).stream().reduce((a,b)->{
                    throw new IllegalStateException("PG 재원 등록이 중복되어 있습니다.");
                }).orElseThrow();
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 배치의 기존 대사 결과를 잠금 조회하여 중복 실행을 막습니다.
     */
    public String lockedStatus(long id) {
        return bank.queryForList("SELECT deposit_status FROM bank_settlement_db.pg_deposit_reconciliations WHERE batch_record_id=? FOR UPDATE",
            String.class,id).stream().findFirst().orElse("PENDING");
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 명세의 상세 결제를 일정한 순서로 잠금 조회합니다.
     */
    public List<Item> lockItems(long id) {
        return bank.query("""
            SELECT * FROM bank_interface_db.interface_pg_batch_item WHERE batch_record_id=? ORDER BY batch_item_id FOR UPDATE
            """,(rs,n)->new Item(rs.getLong("batch_item_id"),rs.getString("payment_id"),rs.getBigDecimal("statement_amount"),
                rs.getBigDecimal("statement_fee")),id);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 명세와 독립 수신된 같은 PG의 결제를 잠금 조회합니다.
     */
    public List<Payment> lockPayment(String pgId,String paymentId) {
        return bank.query("""
            SELECT * FROM bank_interface_db.interface_pg_payment WHERE pg_id=? AND payment_id=? FOR UPDATE
            """,(rs,n)->new Payment(rs.getLong("payment_record_id"),rs.getString("platform_id"),rs.getString("pg_merchant_id"),
                rs.getString("currency"),rs.getBigDecimal("amount_krw"),rs.getBigDecimal("pg_fee_krw"),
                rs.getString("payment_status"),rs.getObject("deposit_id",Long.class),rs.getBigDecimal("allocated_amount")),pgId,paymentId);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 다른 명세에 이미 대사된 결제의 중복 재원 배분을 차단합니다.
     */
    public boolean belongsToOtherBatch(long itemId,long paymentId) {
        return !bank.queryForList("""
            SELECT batch_item_id FROM bank_settlement_db.pg_settlement_reconciliations
            WHERE payment_record_id=? AND batch_item_id<>? AND status='MATCHED' FOR UPDATE
            """,Long.class,paymentId,itemId).isEmpty();
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 입금 대사 결과와 명세 식별 증거를 저장합니다.
     */
    public void saveDeposit(Batch b,Long depositId,BigDecimal actual,String status,String reason) {
        bank.update("""
            INSERT INTO bank_settlement_db.pg_deposit_reconciliations
            (batch_record_id,statement_pg_payout_amount,verified_bank_deposit_amount,core_posted_amount,
             deposit_status,deposit_reason,source_evidence,checked_at,deposit_id)
            VALUES (?,?,?,?,?,?,JSON_OBJECT('batch_record_id',?,'message_id',?,'reason',?),UTC_TIMESTAMP(3),?)
            ON DUPLICATE KEY UPDATE statement_pg_payout_amount=VALUES(statement_pg_payout_amount),
              verified_bank_deposit_amount=VALUES(verified_bank_deposit_amount),core_posted_amount=VALUES(core_posted_amount),
              deposit_status=VALUES(deposit_status),deposit_reason=VALUES(deposit_reason),source_evidence=VALUES(source_evidence),
              checked_at=VALUES(checked_at),deposit_id=VALUES(deposit_id)
            """,b.id(),b.amount(),actual,actual,status,reason,b.id(),b.messageId(),reason,depositId);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 독립 수신 결제와 명세 상세를 비교한 금액·수수료·사유를 저장합니다.
     */
    public void saveItem(Item item,Payment p,String status,String reason) {
        bank.update("""
            INSERT INTO bank_settlement_db.pg_settlement_reconciliations
            (batch_item_id,calculated_pg_expected_amount,statement_pg_settlement_amount,calculated_pg_fee_amount,
             statement_pg_fee_amount,status,reason,input_snapshot,checked_at,payment_record_id)
            VALUES (?,?,?,?,?,?,?,JSON_OBJECT('batch_item_id',?,'payment_record_id',?,'reason',?),UTC_TIMESTAMP(3),?)
            ON DUPLICATE KEY UPDATE calculated_pg_expected_amount=VALUES(calculated_pg_expected_amount),
              statement_pg_settlement_amount=VALUES(statement_pg_settlement_amount),calculated_pg_fee_amount=VALUES(calculated_pg_fee_amount),
              statement_pg_fee_amount=VALUES(statement_pg_fee_amount),status=VALUES(status),reason=VALUES(reason),
              input_snapshot=VALUES(input_snapshot),checked_at=VALUES(checked_at),payment_record_id=VALUES(payment_record_id)
            """,item.id(),p==null?null:p.amount(),item.amount(),p==null?null:p.fee(),item.fee(),status,reason,
                item.id(),p==null?null:p.id(),reason,p==null?null:p.id());
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미연결 결제만 실제 입금에 귀속시켜 재원 중복 연결을 방지합니다.
     */
    public void allocate(Payment p,long depositId) {
        int count=bank.update("""
            UPDATE bank_interface_db.interface_pg_payment SET deposit_id=?,allocated_amount=amount_krw
            WHERE payment_record_id=? AND deposit_id IS NULL AND allocated_amount IS NULL
            """,depositId,p.id());
        if (count!=1) throw new IllegalStateException("결제 재원이 이미 연결되어 대사를 중단했습니다.");
    }
}
