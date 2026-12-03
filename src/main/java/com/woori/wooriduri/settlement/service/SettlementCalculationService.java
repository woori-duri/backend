/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 정산 자격을 재검증하고 계약 수수료를 원 단위 반올림하여 정산액을 계산합니다.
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
     * 날짜: 2026-12-03
     * 기능: 자격 항목을 순회하며 최신 거래 검증과 계산 저장을 항목별 단일 트랜잭션으로 수행합니다.
     */
    public int calculatePending() {
        long after = 0;
        int calculated = 0;
        while (true) {
            var ids = repository.findAfter(after);
            if (ids.isEmpty()) return calculated;
            for (long id : ids) {
                Boolean saved = transaction.execute(tx -> calculateLocked(id));
                if (Boolean.TRUE.equals(saved)) calculated++;
            }
            after = ids.getLast();
        }
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 자격 변경 시 계산을 차단하고 유효한 항목만 계약 근거와 함께 계산 완료 처리합니다.
     */
    private boolean calculateLocked(long id) {
        var facts = eligibility.findLocked(id);
        if (facts.isEmpty()) return false;
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
        var decision = SettlementEligibilityService.decide(facts.get(),now);
        eligibility.save(facts.get(),decision.status(),decision.reason(),decision.qualifiedAt(),now);
        if (!"ELIGIBLE".equals(decision.status())) return false;
        var input = repository.findLocked(id);
        if (input.isEmpty()) return false;
        Amounts amounts;
        try {
            amounts = calculate(input.get());
        } catch (IllegalArgumentException e) {
            repository.block(id,e.getMessage());
            return false;
        }
        repository.save(id,input.get(),amounts.fee(),amounts.seller(),now);
        return true;
    }
}
