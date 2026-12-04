/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 정산 자격을 재검증하고 계약 수수료를 원 단위 반올림하여 정산액을 계산합니다. 선택 기준 시각으로 판정합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementCalculationRepository;
import com.woori.wooriduri.settlement.repository.SettlementCalculationRepository.Input;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettlementCalculationService {
    private final SettlementCalculationRepository repository;
    private final SettlementEligibilityRepository eligibility;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public SettlementCalculationService(SettlementCalculationRepository repository,
            SettlementEligibilityRepository eligibility, @Qualifier("bankDataSource") DataSource dataSource) {
        this(repository,eligibility,new TransactionTemplate(new JdbcTransactionManager(dataSource)),Clock.systemUTC());
    }

    SettlementCalculationService(SettlementCalculationRepository repository, SettlementEligibilityRepository eligibility,
            TransactionTemplate transaction, Clock clock) {
        this.repository = repository;
        this.eligibility = eligibility;
        this.transaction = transaction;
        this.clock = clock;
    }

    record Amounts(BigDecimal fee, BigDecimal seller) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 원 단위 양수 원금과 0~10000bp를 검증하고 합계가 원금인 지급액을 계산합니다.
     */
    static Amounts calculate(Input input) {
        BigDecimal base = input.baseAmount();
        Integer bps = input.feeBps();
        if (base == null || base.signum() <= 0 || base.stripTrailingZeros().scale() > 0
                || base.precision() - base.scale() > 19) {
            throw new IllegalArgumentException("SETTLEMENT_BASE_AMOUNT_INVALID");
        }
        if (bps == null || bps < 0 || bps > 10000) {
            throw new IllegalArgumentException("CONTRACT_FEE_BPS_INVALID");
        }
        BigDecimal fee = base.multiply(BigDecimal.valueOf(bps))
            .divide(BigDecimal.valueOf(10000),0,RoundingMode.HALF_UP);
        return new Amounts(fee,base.subtract(fee));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 최대 백 건을 한 트랜잭션에서 잠금 재검증하고 결과를 묶음 저장하며 실패한 묶음은 롤백합니다.
     */
    public int calculatePending() {
        return calculatePending(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 전달받은 UTC 기준 시각으로 정산·지급 조건을 판단하고 처리 기록은 실제 시각으로 저장합니다.
     */
    public int calculatePending(LocalDateTime asOf) {
        long after=0;
        int calculated=0;
        while (true) {
            var ids=repository.findAfter(after);
            if (ids.isEmpty()) return calculated;
            Integer count=transaction.execute(tx -> calculatePage(ids,asOf));
            if (count!=null) calculated+=count;
            after=ids.getLast();
        }
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 자격을 묶음 재검증한 뒤 유효한 항목의 계약 금액을 계산하고 보류·계산 결과를 함께 저장합니다.
     */
    private int calculatePage(java.util.List<Long> ids, LocalDateTime asOf) {
        var eligibilityRows=new java.util.ArrayList<SettlementEligibilityRepository.Update>();
        var eligibleIds=new java.util.ArrayList<Long>();
        for (var facts : eligibility.findAllLocked(ids)) {
            var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
            var decision=SettlementEligibilityService.decide(facts,asOf);
            eligibilityRows.add(new SettlementEligibilityRepository.Update(facts,decision.status(),decision.reason(),decision.qualifiedAt(),now));
            if ("ELIGIBLE".equals(decision.status())) eligibleIds.add(facts.id());
        }
        eligibility.saveAll(eligibilityRows);
        var rows=new java.util.ArrayList<SettlementCalculationRepository.Update>();
        var blocked=new java.util.ArrayList<SettlementCalculationRepository.Block>();
        for (var locked : repository.findAllLocked(eligibleIds)) {
            Amounts amounts;
            try {
                amounts=calculate(locked.input());
            } catch (IllegalArgumentException e) {
                blocked.add(new SettlementCalculationRepository.Block(locked.id(),e.getMessage()));
                continue;
            }
            rows.add(new SettlementCalculationRepository.Update(locked.id(),locked.input(),amounts.fee(),amounts.seller(),
                LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC)));
        }
        repository.blockAll(blocked);
        repository.saveAll(rows);
        return rows.size();
    }
}
