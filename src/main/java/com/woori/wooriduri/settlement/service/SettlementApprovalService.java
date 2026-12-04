/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 거래 자격과 계산 금액·지급 일정을 재검증한 후 정산을 자동 승인합니다. 선택 기준 시각으로 판정합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementApprovalRepository;
import com.woori.wooriduri.settlement.repository.SettlementApprovalRepository.Input;
import com.woori.wooriduri.settlement.repository.SettlementCalculationRepository;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository;
import java.math.BigDecimal;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettlementApprovalService {
    private final SettlementApprovalRepository repository;
    private final SettlementEligibilityRepository eligibility;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public SettlementApprovalService(SettlementApprovalRepository repository, SettlementEligibilityRepository eligibility,
            @Qualifier("bankDataSource") DataSource dataSource) {
        this(repository,eligibility,new TransactionTemplate(new JdbcTransactionManager(dataSource)),Clock.systemUTC());
    }

    SettlementApprovalService(SettlementApprovalRepository repository, SettlementEligibilityRepository eligibility,
            TransactionTemplate transaction, Clock clock) {
        this.repository = repository;
        this.eligibility = eligibility;
        this.transaction = transaction;
        this.clock = clock;
    }

    public record Result(int approved, int held) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 같은 계약으로 금액·자격 시각·지급 일정을 다시 계산하여 저장 결과의 무결성을 검증합니다.
     */
    static String validate(Input input, LocalDateTime expectedQualifiedAt) {
        if (!input.evidenceValid()) return "APPROVAL_EVIDENCE_CHANGED";
        if (expectedQualifiedAt==null || !expectedQualifiedAt.equals(input.qualifiedAt()))
            return "APPROVAL_QUALIFIED_AT_CHANGED";
        try {
            var amounts = SettlementCalculationService.calculate(new SettlementCalculationRepository.Input(
                input.contractId(),input.version(),input.currentBase(),input.feeBps()));
            if (!equal(input.base(),input.currentBase()) || !equal(input.fee(),amounts.fee())
                    || !equal(input.seller(),amounts.seller()) || !equal(input.platform(),amounts.fee())
                    || !equal(input.discount(),BigDecimal.ZERO) || !equal(input.pgFee(),BigDecimal.ZERO))
                return "APPROVAL_AMOUNT_MISMATCH";
            var schedule = SettlementScheduleService.calculate(expectedQualifiedAt,input.cycle());
            if (!schedule.date().equals(input.payoutDate()) || !schedule.utcTime().equals(input.scheduledAt()))
                return "APPROVAL_SCHEDULE_CHANGED";
        } catch (IllegalArgumentException e) {
            return "APPROVAL_POLICY_INVALID";
        }
        return null;
    }

    private static boolean equal(BigDecimal a, BigDecimal b) { return a!=null && b!=null && a.compareTo(b)==0; }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 최대 백 건을 한 트랜잭션에서 잠금 재검증하고 결과를 묶음 저장하며 실패한 묶음은 롤백합니다.
     */
    public Result approvePending() {
        return approvePending(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 전달받은 UTC 기준 시각으로 정산·지급 조건을 판단하고 처리 기록은 실제 시각으로 저장합니다.
     */
    public Result approvePending(LocalDateTime asOf) {
        long after=0;
        int approved=0,held=0;
        while (true) {
            var ids=repository.findAfter(after);
            if (ids.isEmpty()) return new Result(approved,held);
            Result page=transaction.execute(tx -> {
                var facts=eligibility.findAllForApproval(ids).stream().collect(
                    java.util.stream.Collectors.toMap(f -> f.id(),f -> f));
                var approvals=new java.util.ArrayList<SettlementApprovalRepository.Approval>();
                var holds=new java.util.ArrayList<SettlementApprovalRepository.Hold>();
                var protectedIds=ids.stream().filter(facts::containsKey).toList();
                for (var input : repository.findAllLocked(protectedIds)) {
                    var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
                    var decision=SettlementEligibilityService.decide(facts.get(input.id()),asOf);
                    String reason="ELIGIBLE".equals(decision.status())
                        ? validate(input,decision.qualifiedAt()) : decision.reason();
                    if (reason!=null) holds.add(new SettlementApprovalRepository.Hold(input.id(),reason,now));
                    else approvals.add(new SettlementApprovalRepository.Approval(input.id(),now));
                }
                repository.holdAll(holds);
                int count=repository.approveAll(approvals);
                return new Result(count,holds.size());
            });
            if (page!=null) { approved+=page.approved(); held+=page.held(); }
            after=ids.getLast();
        }
    }
}
