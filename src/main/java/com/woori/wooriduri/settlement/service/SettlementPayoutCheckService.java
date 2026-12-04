/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 승인 정산의 지급 시각·수취 계좌·입금 대사·재원을 검증하고 결과를 기록합니다. 선택 기준 시각으로 판정합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository;
import com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository.Facts;
import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class SettlementPayoutCheckService {
    private final SettlementPayoutCheckRepository repository;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ObjectMapper json;

    @Autowired
    public SettlementPayoutCheckService(SettlementPayoutCheckRepository repository,
            @Qualifier("bankDataSource") DataSource dataSource, ObjectMapper json) {
        this(repository,new TransactionTemplate(new JdbcTransactionManager(dataSource)),Clock.systemUTC(),json);
    }
    SettlementPayoutCheckService(SettlementPayoutCheckRepository repository, TransactionTemplate transaction, Clock clock, ObjectMapper json) {
        this.repository = repository;
        this.transaction = transaction;
        this.clock = clock;
        this.json = json;
    }
    record Decision(String status,String fund,String seller,String duplicate,String hold,BigDecimal available,List<String> reasons) {}
    public record Result(int payable,int waiting,int held,int excluded) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 판매자·플랫폼 합계 재원을 검사하고 시간 대기·보류·중복 제외를 구분합니다.
     */
    static Decision decide(Facts f) {
        var reasons = new ArrayList<String>();
        String fund = "WAITING_DATA";
        BigDecimal available = null;
        boolean amountsValid = f.sellerAmount()!=null && f.platformAmount()!=null && f.baseAmount()!=null
            && f.sellerAmount().signum()>=0 && f.platformAmount().signum()>=0 && f.baseAmount().signum()>0
            && f.sellerAmount().add(f.platformAmount()).compareTo(f.baseAmount())==0;
        if (f.depositMatched() && f.paymentLinked() && f.allocated()!=null && f.depositAvailable()!=null && f.accountAvailable()!=null) {
            available = f.allocated().min(f.depositAvailable()).min(f.accountAvailable());
            fund = amountsValid && available.compareTo(f.baseAmount())>=0 ? "SUFFICIENT" : "INSUFFICIENT";
        }
        if (f.reconciliationMismatch()) fund = "MISMATCHED";
        String seller = f.recipientValid() ? "VALID" : "INVALID";
        String duplicate = f.duplicate() ? "DUPLICATE" : "CLEAR";
        String hold = f.held() || !f.tradeClear() || f.canceled() || !f.approved() ? "HELD" : "CLEAR";
        if (!f.approved()) reasons.add("SETTLEMENT_NOT_APPROVED");
        if (!amountsValid) reasons.add("SETTLEMENT_AMOUNT_INVALID");
        if (f.canceled()) reasons.add("TRADE_CANCELED_OR_REFUNDED");
        if (f.held()) reasons.add("TRADE_OR_REFUND_HELD");
        if (!f.tradeClear()) reasons.add("TRADE_CHANGED_OR_BLOCKED");
        if (f.duplicate()) reasons.add("PAYOUT_INSTRUCTION_EXISTS");
        if (!f.recipientValid()) reasons.add("RECIPIENT_ACCOUNT_INVALID");
        if (f.depositId()!=null && !f.sourceAccountValid()) reasons.add("SOURCE_ACCOUNT_INVALID");
        if (!f.due()) reasons.add("PAYOUT_NOT_DUE");
        if (!f.orderCompleted()) reasons.add("SERVICE_NOT_COMPLETED");
        if (!"SUFFICIENT".equals(fund)) reasons.add("FUND_" + fund);
        String status;
        if (f.canceled() || f.duplicate() || (f.sellerAmount()!=null && f.sellerAmount().signum()==0)) {
            status = "EXCLUDED";
            if (f.sellerAmount()!=null && f.sellerAmount().signum()==0) reasons.add("ZERO_SELLER_AMOUNT");
        } else if (!f.approved() || !amountsValid || f.held() || !f.tradeClear() || !f.recipientValid()
                || (f.depositId()!=null && !f.sourceAccountValid()) || f.reconciliationMismatch()) {
            status = "HELD";
        } else if (!f.due() || !f.orderCompleted() || !"SUFFICIENT".equals(fund)) {
            status = "WAITING";
        } else status = "PAYABLE";
        return new Decision(status,fund,seller,duplicate,hold,available,List.copyOf(reasons));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 최대 백 건을 한 트랜잭션에서 잠금 재검증하고 결과를 묶음 저장하며 실패한 묶음은 롤백합니다.
     */
    public Result checkPending() {
        return checkPending(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 전달받은 UTC 기준 시각으로 정산·지급 조건을 판단하고 처리 기록은 실제 시각으로 저장합니다.
     */
    public Result checkPending(LocalDateTime asOf) {
        long after=0;
        int payable=0,waiting=0,held=0,excluded=0;
        while (true) {
            var ids=repository.findAfter(after);
            if (ids.isEmpty()) return new Result(payable,waiting,held,excluded);
            Result page=transaction.execute(tx -> {
                var rows=new ArrayList<SettlementPayoutCheckRepository.Update>();
                int pagePayable=0,pageWaiting=0,pageHeld=0,pageExcluded=0;
                for (var facts : repository.findAllLocked(ids,asOf)) {
                    if (facts.payoutDate()==null || facts.sellerAmount()==null) continue;
                    var decision=decide(facts);
                    var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
                    rows.add(new SettlementPayoutCheckRepository.Update(facts,decision.status(),decision.fund(),decision.seller(),
                        decision.duplicate(),decision.hold(),decision.available(),json.writeValueAsString(decision.reasons()),
                        json.writeValueAsString(Map.of("facts",facts,"result",decision)),now));
                    switch (decision.status()) {
                        case "PAYABLE" -> pagePayable++;
                        case "WAITING" -> pageWaiting++;
                        case "HELD" -> pageHeld++;
                        case "EXCLUDED" -> pageExcluded++;
                        default -> throw new IllegalStateException("지급 검사 결과 오류");
                    }
                }
                repository.saveAll(rows);
                return new Result(pagePayable,pageWaiting,pageHeld,pageExcluded);
            });
            if (page!=null) {
                payable+=page.payable(); waiting+=page.waiting(); held+=page.held(); excluded+=page.excluded();
            }
            after=ids.getLast();
        }
    }
}
