/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 취소 여부와 재원 대사를 분리하여 명세·입금이 일치한 결제의 재원 귀속을 원자적으로 확정합니다.
 */
package com.woori.wooriduri.settlement.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import com.woori.wooriduri.corebank.service.CoreDepositReconciliationService;
import com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository;
import com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository.Batch;
import com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository.Item;
import com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository.Payment;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PgFundingReconciliationService {
    private final PgFundingReconciliationRepository repository;
    private final CoreDepositReconciliationService deposits;
    private final TransactionTemplate transaction;
    public PgFundingReconciliationService(PgFundingReconciliationRepository repository,
            CoreDepositReconciliationService deposits,@Qualifier("bankDataSource") DataSource source) {
        this.repository=repository;this.deposits=deposits;
        transaction=new TransactionTemplate(new JdbcTransactionManager(source));
    }
    public record Result(int matched,int waiting,int mismatched) {}
    private record Checked(Item item,Payment payment,String reason) {}
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미완료 명세를 순회하며 각 배치의 입금·명세·결제 연결을 같은 은행 트랜잭션으로 처리합니다.
     */
    public Result reconcilePending() {
        int matched=0,waiting=0,mismatched=0;
        long after=0;
        while (true) {
            var ids=repository.findAfter(after);
            if (ids.isEmpty()) break;
            for (long id:ids) {
                String status=transaction.execute(tx->reconcile(id));
                if ("MATCHED".equals(status)) matched++;
                else if ("MISMATCHED".equals(status)) mismatched++;
                else if (!"SKIPPED".equals(status)) waiting++;
            }
            after=ids.getLast();
        }
        return new Result(matched,waiting,mismatched);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 모든 상세 검증이 성공할 때만 재원을 연결하며 누락·불일치·중복 입금은 지급에서 제외합니다.
     */
    private String reconcile(long id) {
        Batch batch=repository.lockBatch(id);
        String previous=repository.lockedStatus(id);
        if (List.of("MATCHED","MISMATCHED").contains(previous)) return "SKIPPED";
        var candidates=deposits.lock(batch.pgId(),batch.batchId());
        if (candidates.isEmpty()) {
            repository.saveDeposit(batch,null,null,"WAITING_DEPOSIT","DEPOSIT_MISSING");return "WAITING_DEPOSIT";
        }
        if (candidates.size()!=1) {
            repository.saveDeposit(batch,null,null,"MISMATCHED","DUPLICATE_DEPOSIT");return "MISMATCHED";
        }
        var deposit=candidates.getFirst();
        if (!"SUCCEEDED".equals(deposit.status())) {
            repository.saveDeposit(batch,deposit.id(),deposit.amount(),"WAITING_CORE","DEPOSIT_NOT_SUCCEEDED");return "WAITING_CORE";
        }
        // 이미 대사되거나 사용한 입금은 기존 연결을 덮어쓰지 않는다.
        if (!"PENDING".equals(deposit.reconciliation()) || deposit.used().signum()!=0 || deposit.manifestId()!=null) {
            repository.saveDeposit(batch,null,deposit.amount(),"MISMATCHED","DEPOSIT_ALREADY_RECONCILED");return "MISMATCHED";
        }
        var items=repository.lockItems(id);
        String mismatch=batchReason(batch,items,deposit.amount(),deposit.accountId());
        var checked=new ArrayList<Checked>();
        boolean missing=false;
        for (Item item:items) {
            var payments=repository.lockPayment(batch.pgId(),item.paymentId());
            Payment payment=payments.size()==1?payments.getFirst():null;
            String reason=payment==null?"PAYMENT_MISSING":paymentReason(batch,item,payment);
            if (reason==null && repository.belongsToOtherBatch(item.id(),payment.id())) reason="PAYMENT_ALREADY_RECONCILED";
            if (payment==null) missing=true;
            else if (reason!=null && mismatch==null) mismatch=reason;
            checked.add(new Checked(item,payment,reason));
        }
        if (mismatch==null && missing) {
            for (var row:checked) repository.saveItem(row.item(),row.payment(),"WAITING_DATA","BATCH_PAYMENT_MISSING");
            repository.saveDeposit(batch,deposit.id(),deposit.amount(),"PENDING","PAYMENT_MISSING");return "PENDING";
        }
        if (mismatch!=null) {
            for (var row:checked) repository.saveItem(row.item(),row.payment(),
                row.payment()==null?"WAITING_DATA":"MISMATCHED",row.reason()==null?mismatch:row.reason());
            repository.saveDeposit(batch,deposit.id(),deposit.amount(),"MISMATCHED",mismatch);
            deposits.complete(deposit.id(),batch.messageId(),false);return "MISMATCHED";
        }
        for (var row:checked) {
            repository.allocate(row.payment(),deposit.id());
            repository.saveItem(row.item(),row.payment(),"MATCHED",null);
        }
        repository.saveDeposit(batch,deposit.id(),deposit.amount(),"MATCHED",null);
        deposits.complete(deposit.id(),batch.messageId(),true);
        return "MATCHED";
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 통화·재원 계좌·명세 건수와 합계·실제 입금액을 비교합니다.
     */
    static String batchReason(Batch b,List<Item> items,BigDecimal actual,long accountId) {
        if (!b.applied()) return "MANIFEST_NOT_APPLIED";
        if (!"KRW".equals(b.currency())) return "CURRENCY_MISMATCH";
        if (b.fundId()==null || b.fundId()!=accountId) return "FUND_ACCOUNT_MISMATCH";
        if (b.count()!=items.size() || items.isEmpty()) return "STATEMENT_COUNT_MISMATCH";
        if (items.stream().map(Item::paymentId).distinct().count()!=items.size()) return "DUPLICATE_PAYMENT";
        BigDecimal sum=items.stream().map(Item::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
        if (sum.compareTo(b.amount())!=0 || actual.compareTo(b.amount())!=0) return "DEPOSIT_AMOUNT_MISMATCH";
        return null;
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 승인·취소 결제의 명세 금액과 재원 귀속을 검증하고 취소에 따른 지급 제외는 지급 심사에 맡깁니다.
     */
    static String paymentReason(Batch b,Item item,Payment p) {
        if (!b.platform().equals(p.platform()) || !b.mid().equals(p.mid())) return "PAYMENT_OWNER_MISMATCH";
        if (!b.currency().equals(p.currency())) return "PAYMENT_CURRENCY_MISMATCH";
        // 명세에 포함되어 실제 입금된 취소 결제도 반환할 재원 연결을 보존한다.
        // 지급 심사와 계정계가 취소 결제의 지급을 별도로 차단한다.
        if (!List.of("APPROVED","CANCELED").contains(p.status())) return "PAYMENT_NOT_APPROVED";
        if (p.depositId()!=null || p.allocated()!=null) return "PAYMENT_ALREADY_ALLOCATED";
        if (p.amount().compareTo(item.amount())!=0) return "PAYMENT_AMOUNT_MISMATCH";
        if (p.fee().signum()!=0 || item.fee().signum()!=0) return "PG_FEE_MISMATCH";
        return null;
    }
}
