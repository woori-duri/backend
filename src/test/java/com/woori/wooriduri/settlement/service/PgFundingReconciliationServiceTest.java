/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 실제 은행 DB에서 정상·취소 혼합 배치의 재원 보존·중복 배분 방지·불일치·롤백을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import com.woori.wooriduri.corebank.service.CoreDepositReconciliationService;
import com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository;

@SpringBootTest
@Import(PgFundingReconciliationServiceTest.Transactions.class)
@Transactional(transactionManager="pgFundingTestTransactions")
class PgFundingReconciliationServiceTest {
    @TestConfiguration(proxyBeanMethods=false)
    static class Transactions {
        @Bean("pgFundingTestTransactions")
        JdbcTransactionManager transactions(@Qualifier("bankDataSource") DataSource source) { return new JdbcTransactionManager(source); }
    }
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired @Qualifier("bankDataSource") DataSource source;
    @Autowired PgFundingReconciliationRepository repository;
    @Autowired CoreDepositReconciliationService deposits;
    private PgFundingReconciliationService service;
    private long batch;
    private long deposit;
    private long item;

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 기존 PG 원천 한 배치를 롤백되는 테스트 트랜잭션에 격리하고 해당 배치만 실행합니다.
     */
    @BeforeEach
    void prepare() {
        long original=bank.queryForObject("SELECT MIN(batch_record_id) FROM bank_interface_db.interface_pg_batch WHERE declared_count>=2",Long.class);
        String key="FR-"+java.util.UUID.randomUUID();
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
            (direction,peer_type,peer_id,message_type,external_id,payload,payload_hash,status,created_at)
            SELECT direction,peer_type,peer_id,message_type,?,'{}',REPEAT('a',64),'APPLIED',UTC_TIMESTAMP(3)
            FROM bank_interface_db.interface_message m JOIN bank_interface_db.interface_pg_batch b ON b.message_id=m.message_id
            WHERE b.batch_record_id=?
            """,key,original);
        long message=bank.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        bank.update("""
            INSERT INTO bank_interface_db.interface_pg_batch
            (message_id,pg_id,batch_id,platform_code,mid,account_ref,currency,declared_count,declared_amount)
            SELECT ?,pg_id,?,platform_code,mid,account_ref,currency,declared_count,declared_amount
            FROM bank_interface_db.interface_pg_batch WHERE batch_record_id=?
            """,message,key,original);
        batch=bank.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        bank.update("""
            INSERT INTO bank_interface_db.interface_pg_payment
            (source_message_id,pg_id,payment_id,platform_id,merchant_id,order_id,pg_merchant_id,amount_krw,
             cancel_amount_krw,pg_fee_krw,currency,payment_status,approved_at,canceled_at,source_revision)
            SELECT ?,p.pg_id,CONCAT(?,i.batch_item_id),p.platform_id,p.merchant_id,p.order_id,p.pg_merchant_id,
              p.amount_krw,p.cancel_amount_krw,p.pg_fee_krw,p.currency,p.payment_status,p.approved_at,p.canceled_at,p.source_revision
            FROM bank_interface_db.interface_pg_batch_item i
            JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id=i.batch_record_id
            JOIN bank_interface_db.interface_pg_payment p ON p.pg_id=b.pg_id AND p.payment_id=i.payment_id
            WHERE b.batch_record_id=?
            """,message,key,original);
        bank.update("""
            INSERT INTO bank_interface_db.interface_pg_batch_item (batch_record_id,payment_id,statement_amount,statement_fee)
            SELECT ?,CONCAT(?,batch_item_id),statement_amount,statement_fee
            FROM bank_interface_db.interface_pg_batch_item WHERE batch_record_id=?
            """,batch,key,original);
        bank.update("""
            INSERT INTO bank_core_db.core_deposit
            (external_deposit_id,pg_id,account_id,counter_account_id,amount,payload_hash,deposit_status,
             reserved_amount,paid_amount,returned_amount,deposited_at,bank_transaction_ref,manifest_message_id,reconciliation_status)
            SELECT ?,d.pg_id,d.account_id,d.counter_account_id,d.amount,REPEAT('b',64),'SUCCEEDED',
              0,0,0,UTC_TIMESTAMP(3),?,NULL,'PENDING'
            FROM bank_core_db.core_deposit d JOIN bank_interface_db.interface_pg_batch b
            ON b.pg_id=d.pg_id AND b.batch_id=d.external_deposit_id WHERE b.batch_record_id=? LIMIT 1
            """,key,key,original);
        deposit=bank.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        item=bank.queryForObject("SELECT MIN(batch_item_id) FROM bank_interface_db.interface_pg_batch_item WHERE batch_record_id=?",Long.class,batch);
        var isolated=spy(new PgFundingReconciliationRepository(bank));
        doAnswer(call->(long)call.getArgument(0)==0?java.util.List.of(batch):java.util.List.of()).when(isolated).findAfter(anyLong());
        service=new PgFundingReconciliationService(isolated,deposits,source);
    }
    @Test
    void matchesAllocatesAndDoesNotRepeat() {
        assertEquals(new PgFundingReconciliationService.Result(1,0,0),service.reconcilePending());
        assertEquals("MATCHED",coreStatus());
        int count=bank.queryForObject("SELECT declared_count FROM bank_interface_db.interface_pg_batch WHERE batch_record_id=?",Integer.class,batch);
        assertEquals(count,bank.queryForObject("SELECT COUNT(*) FROM bank_interface_db.interface_pg_payment WHERE deposit_id=? AND allocated_amount=amount_krw",Integer.class,deposit));
        assertEquals(new PgFundingReconciliationService.Result(0,0,0),service.reconcilePending());
    }
    @Test
    void mismatchedDepositDoesNotAllocate() {
        bank.update("UPDATE bank_interface_db.interface_pg_batch SET declared_amount=declared_amount+1 WHERE batch_record_id=?",batch);
        assertEquals(new PgFundingReconciliationService.Result(0,0,1),service.reconcilePending());
        assertEquals("MISMATCH",coreStatus());
        assertEquals(0,allocations());
    }
    @Test
    void missingPaymentWaitsAndCanBeRetried() {
        String payment=bank.queryForObject("SELECT payment_id FROM bank_interface_db.interface_pg_batch_item WHERE batch_item_id=?",String.class,item);
        bank.update("UPDATE bank_interface_db.interface_pg_batch_item SET payment_id='MISSING-FUNDING-TEST' WHERE batch_item_id=?",item);
        assertEquals(new PgFundingReconciliationService.Result(0,1,0),service.reconcilePending());
        assertEquals("PENDING",coreStatus());
        assertEquals(0,allocations());
        bank.update("UPDATE bank_interface_db.interface_pg_batch_item SET payment_id=? WHERE batch_item_id=?",payment,item);
        assertEquals(1,service.reconcilePending().matched());
    }
    @Test
    void nonzeroFeeBlocksWholeBatch() {
        bank.update("UPDATE bank_interface_db.interface_pg_batch_item SET statement_fee=1 WHERE batch_item_id=?",item);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(0,allocations());
    }
    @Test
    void paymentAlreadyAllocatedIsNotOverwritten() {
        bank.update("""
            UPDATE bank_interface_db.interface_pg_payment p
            JOIN bank_interface_db.interface_pg_batch_item i ON i.payment_id=p.payment_id
            JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id=i.batch_record_id AND b.pg_id=p.pg_id
            SET p.deposit_id=?,p.allocated_amount=p.amount_krw WHERE i.batch_item_id=?
            """,deposit,item);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(1,allocations());
    }
    @Test
    void differentMerchantBlocksBatch() {
        bank.update("UPDATE bank_interface_db.interface_pg_batch SET mid='WRONG-MID' WHERE batch_record_id=?",batch);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(0,allocations());
    }
    @Test
    void differentCurrencyBlocksBatch() {
        bank.update("UPDATE bank_interface_db.interface_pg_batch SET currency='USD' WHERE batch_record_id=?",batch);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(0,allocations());
    }
    @Test
    void wrongCountBlocksBatch() {
        bank.update("UPDATE bank_interface_db.interface_pg_batch SET declared_count=declared_count+1 WHERE batch_record_id=?",batch);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(0,allocations());
    }
    @Test
    void duplicateDepositDoesNotSelectOneArbitrarily() {
        bank.update("""
            INSERT INTO bank_core_db.core_deposit
            (external_deposit_id,pg_id,account_id,counter_account_id,amount,payload_hash,deposit_status,
             deposited_at,bank_transaction_ref,reconciliation_status)
            SELECT external_deposit_id,pg_id,account_id,counter_account_id,amount,payload_hash,deposit_status,
                   deposited_at,CONCAT('DUP-',bank_transaction_ref),'PENDING'
            FROM bank_core_db.core_deposit WHERE deposit_id=?
            """,deposit);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals("PENDING",coreStatus());
        assertEquals(0,allocations());
    }
    @Test
    void failedWriteRollsBackBatch() {
        var failing=spy(new PgFundingReconciliationRepository(bank));
        doAnswer(call->(long)call.getArgument(0)==0?java.util.List.of(batch):java.util.List.of()).when(failing).findAfter(anyLong());
        doAnswer(call->{call.callRealMethod();throw new IllegalStateException("테스트 저장 실패");}).when(failing).allocate(any(),anyLong());
        // 독립 저장점으로 내부 실패가 바깥 테스트 전체를 rollback-only로 만들지 않게 한다.
        var nested=new TransactionTemplate(new JdbcTransactionManager(source));
        nested.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        assertThrows(IllegalStateException.class,()->nested.execute(tx->{
            new PgFundingReconciliationService(failing,deposits,source).reconcilePending();return null;
        }));
        assertEquals(0,allocations());
        assertEquals("PENDING",coreStatus());
        assertEquals(0,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.pg_deposit_reconciliations WHERE batch_record_id=?",Integer.class,batch));
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 취소 결제와 정상 결제의 재원을 모두 원래 금액으로 연결하고 반복 실행 시 배분을 늘리지 않는지 검증합니다.
     */
    @Test
    void canceledPaymentDoesNotBlockHealthyPaymentsOrLoseReturnFunds() {
        cancelPayment();
        assertEquals(new PgFundingReconciliationService.Result(1,0,0),service.reconcilePending());
        assertEquals("MATCHED",coreStatus());
        int count=allocations();
        assertTrue(count>=2);
        assertEquals(count,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.pg_settlement_reconciliations r JOIN bank_interface_db.interface_pg_batch_item i ON i.batch_item_id=r.batch_item_id WHERE i.batch_record_id=? AND r.status='MATCHED'",Integer.class,batch));
        assertEquals(1,bank.queryForObject("SELECT COUNT(*) FROM bank_interface_db.interface_pg_payment WHERE deposit_id=? AND payment_status='CANCELED' AND allocated_amount=amount_krw",Integer.class,deposit));
        var total=bank.queryForObject("SELECT SUM(allocated_amount) FROM bank_interface_db.interface_pg_payment WHERE deposit_id=?",java.math.BigDecimal.class,deposit);
        var amount=bank.queryForObject("SELECT amount FROM bank_core_db.core_deposit WHERE deposit_id=?",java.math.BigDecimal.class,deposit);
        assertEquals(0,amount.compareTo(total));
        assertEquals(new PgFundingReconciliationService.Result(0,0,0),service.reconcilePending());
        assertEquals(count,allocations());
        assertEquals(0,total.compareTo(bank.queryForObject("SELECT SUM(allocated_amount) FROM bank_interface_db.interface_pg_payment WHERE deposit_id=?",java.math.BigDecimal.class,deposit)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 취소 상태여도 실제 입금이 명세보다 부족하면 재원을 연결하지 않는지 검증합니다.
     */
    @Test
    void canceledPaymentDoesNotHideDepositShortfall() {
        cancelPayment();
        bank.update("UPDATE bank_core_db.core_deposit SET amount=amount-1 WHERE deposit_id=?",deposit);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(0,allocations());
        assertEquals("MISMATCH",coreStatus());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 취소 결제도 명세와 결제 금액이 다르면 배치 대사를 통과하지 못하는지 검증합니다.
     */
    @Test
    void canceledPaymentStillRequiresMatchingAmount() {
        cancelPayment();
        bank.update("UPDATE bank_interface_db.interface_pg_payment SET amount_krw=amount_krw+1,cancel_amount_krw=cancel_amount_krw+1 WHERE deposit_id IS NULL AND payment_id=(SELECT payment_id FROM bank_interface_db.interface_pg_batch_item WHERE batch_item_id=?)",item);
        assertEquals(1,service.reconcilePending().mismatched());
        assertEquals(0,allocations());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 혼합 배치의 두 번째 재원 배분 실패 시 앞선 배분까지 롤백하고 재실행하면 한 번만 배분되는지 검증합니다.
     */
    @Test
    void mixedBatchRollsBackPartialAllocationAndRecoversOnce() {
        cancelPayment();
        var failing=spy(new PgFundingReconciliationRepository(bank));
        doAnswer(call->(long)call.getArgument(0)==0?java.util.List.of(batch):java.util.List.of()).when(failing).findAfter(anyLong());
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call->{
            call.callRealMethod();
            if(calls.incrementAndGet()==2) throw new IllegalStateException("두 번째 배분 실패");
            return null;
        }).when(failing).allocate(any(),anyLong());
        var nested=new TransactionTemplate(new JdbcTransactionManager(source));
        nested.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        assertThrows(IllegalStateException.class,()->nested.execute(tx->{
            new PgFundingReconciliationService(failing,deposits,source).reconcilePending();return null;
        }));
        assertEquals(0,allocations());
        assertEquals("PENDING",coreStatus());
        assertEquals(0,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.pg_settlement_reconciliations r JOIN bank_interface_db.interface_pg_batch_item i ON i.batch_item_id=r.batch_item_id WHERE i.batch_record_id=?",Integer.class,batch));
        assertEquals(1,service.reconcilePending().matched());
        int count=allocations();
        assertTrue(count>=2);
        assertEquals(0,service.reconcilePending().matched());
        assertEquals(count,allocations());
    }

    private void cancelPayment() {
        bank.update("""
            UPDATE bank_interface_db.interface_pg_payment p
            JOIN bank_interface_db.interface_pg_batch_item i ON i.payment_id=p.payment_id
            JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id=i.batch_record_id AND b.pg_id=p.pg_id
            SET p.payment_status='CANCELED',p.cancel_amount_krw=p.amount_krw,p.canceled_at=UTC_TIMESTAMP(3)
            WHERE i.batch_item_id=?
            """,item);
    }
    private int allocations() { return bank.queryForObject("SELECT COUNT(*) FROM bank_interface_db.interface_pg_payment WHERE deposit_id=?",Integer.class,deposit); }
    private String coreStatus() { return bank.queryForObject("SELECT reconciliation_status FROM bank_core_db.core_deposit WHERE deposit_id=?",String.class,deposit); }
}
