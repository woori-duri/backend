/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 연결된 계약의 시작 이벤트와 경과 일수로 정산 자격을 판정합니다. 선택 기준 시각으로 판정합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 팀 규칙(정산은 무조건 서비스 이용 완료 후)에 맞춰, 결제 승인 기준 계약도 이용 완료 시각부터 경과 일수를 세게 바꿨습니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository.Facts;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettlementEligibilityService {
    private final SettlementEligibilityRepository repository;
    private final TransactionTemplate transaction;
    private final Clock clock;
    @Autowired
    public SettlementEligibilityService(SettlementEligibilityRepository repository,
            @Qualifier("bankDataSource") DataSource dataSource) {
        this(repository, new TransactionTemplate(new JdbcTransactionManager(dataSource)), Clock.systemUTC());
    }
    SettlementEligibilityService(SettlementEligibilityRepository repository, TransactionTemplate transaction, Clock clock) {
        this.repository=repository; this.transaction=transaction; this.clock=clock;
    }
    record Decision(String status, String reason, LocalDateTime qualifiedAt) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 최대 백 건을 한 트랜잭션에서 잠금 재검증하고 결과를 묶음 저장하며 실패한 묶음은 롤백합니다.
     */
    public int evaluatePending() {
        return evaluatePending(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 전달받은 UTC 기준 시각으로 정산·지급 조건을 판단하고 처리 기록은 실제 시각으로 저장합니다.
     */
    public int evaluatePending(LocalDateTime asOf) {
        long after=0;
        int updated=0;
        while (true) {
            var ids=repository.findAfter(after);
            if (ids.isEmpty()) return updated;
            Integer count=transaction.execute(tx -> {
                var rows=new java.util.ArrayList<SettlementEligibilityRepository.Update>();
                for (var facts : repository.findAllLocked(ids)) {
                    var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
                    var decision=decide(facts,asOf);
                    rows.add(new SettlementEligibilityRepository.Update(facts,decision.status(),decision.reason(),decision.qualifiedAt(),now));
                }
                repository.saveAll(rows);
                return rows.size();
            });
            if (count!=null) updated+=count;
            after=ids.getLast();
        }
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 취소·보류·대사 최신성을 확인하고 계약 이벤트 시각에 한국 달력일을 더해 자격을 판정합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 결제 승인 기준 계약이어도 결제 시각 대신 서비스 이용 완료 시각을 기준으로 삼고, 이용 전이면 이용 대기로 둡니다.
     */
    static Decision decide(Facts f, LocalDateTime now) {
        if (f.canceled() || "COMPLETED".equals(f.refundStatus()) || "BANK_RETURNED".equals(f.refundStatus()))
            return result("EXCLUDED","TRADE_CANCELED_OR_REFUNDED");
        if (f.held() || (f.refundStatus()!=null && !"REJECTED".equals(f.refundStatus())))
            return result("HELD","TRADE_OR_REFUND_HELD");
        if (!f.participantsActive()) return result("HELD","PARTICIPANT_NOT_ACTIVE");
        if (!f.contractValid()) return result("HELD","LINKED_CONTRACT_INVALID");
        if ("MISMATCHED".equals(f.tradeStatus())) return result("HELD","TRADE_MISMATCHED");
        if (f.paymentStatus()==null) return result("WAITING_PAYMENT","PAYMENT_NOT_RECEIVED");
        if (!"MATCHED".equals(f.tradeStatus()) || !f.revisionCurrent())
            return result("WAITING_TRADE","RECONCILIATION_REQUIRED");
        if (!f.identityValid()) return result("HELD","TRADE_IDENTITY_OR_AMOUNT_MISMATCH");
        if (!"APPROVED".equals(f.paymentStatus())) return result("HELD","PAYMENT_NOT_APPROVED");
        if (!"PAID".equals(f.orderStatus()) && !"COMPLETED".equals(f.orderStatus()))
            return result("HELD","ORDER_STATUS_INVALID");
        int days;
        try {
            if (f.days()==null || !f.days().matches("[0-9]+")) return result("HELD","CONFIRM_RULE_INVALID");
            days=Integer.parseInt(f.days());
        } catch (NumberFormatException e) { return result("HELD","CONFIRM_RULE_INVALID"); }
        LocalDateTime eventAt;
        if ("PG".equals(f.source()) && "PAYMENT_APPROVED".equals(f.event())) {
            // 결제 승인만으로는 정산하지 않는다. 이용 완료 이벤트 종류는 계약에 없으므로 완료 시각만 확인한다.
            if (!"COMPLETED".equals(f.orderStatus()) || f.completedAt()==null)
                return result("WAITING_USAGE","SERVICE_NOT_COMPLETED");
            eventAt=f.completedAt();
        } else if ("PLATFORM".equals(f.source()) &&
                ("FLIGHT_COMPLETED".equals(f.event()) || "DELIVERY_COMPLETED".equals(f.event()))) {
            if (!"COMPLETED".equals(f.orderStatus()) || f.completedAt()==null)
                return result("WAITING_USAGE","SERVICE_NOT_COMPLETED");
            if (!f.event().equals(f.completionEvent())) return result("HELD","COMPLETION_EVENT_MISMATCH");
            eventAt=f.completedAt();
        } else return result("HELD","CONFIRM_RULE_UNSUPPORTED");
        LocalDateTime qualified;
        try {
            qualified=eventAt.atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.of("Asia/Seoul"))
                .plusDays(days).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (java.time.DateTimeException e) { return result("HELD","CONFIRM_RULE_INVALID"); }
        if (qualified.isAfter(now)) return result("WAITING_USAGE","CONFIRM_DAYS_NOT_ELAPSED");
        return new Decision("ELIGIBLE",null,qualified);
    }
    private static Decision result(String status,String reason) { return new Decision(status,reason,null); }
}
