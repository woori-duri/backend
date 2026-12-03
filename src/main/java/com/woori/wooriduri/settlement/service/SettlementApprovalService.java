/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 거래 자격과 계산 금액·지급 일정을 재검증한 후 정산을 자동 승인합니다.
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
     * 날짜: 2026-12-03
     * 기능: 미승인 항목별 트랜잭션에서 최신 자격과 계산 근거를 검증하고 자동 승인·보류합니다.
     */
    public Result approvePending() {
        long after = 0;
        int approved = 0;
        int held = 0;
        while (true) {
            var ids = repository.findAfter(after);
            if (ids.isEmpty()) return new Result(approved,held);
            for (long id : ids) {
                String outcome = transaction.execute(tx -> {
                    var facts = eligibility.findForApproval(id);
                    if (facts.isEmpty()) return "SKIPPED";
                    var input = repository.findLocked(id);
                    if (input.isEmpty()) return "SKIPPED";
                    var now = LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
                    var decision = SettlementEligibilityService.decide(facts.get(),now);
                    String reason = "ELIGIBLE".equals(decision.status())
                        ? validate(input.get(),decision.qualifiedAt()) : decision.reason();
                    if (reason!=null) {
                        repository.hold(id,reason,now);
                        return "HELD";
                    }
                    return repository.approve(id,now)==1 ? "APPROVED" : "SKIPPED";
                });
                if ("APPROVED".equals(outcome)) approved++;
                if ("HELD".equals(outcome)) held++;
            }
            after = ids.getLast();
        }
    }
}
