/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 정산 저장소의 실제 변경과 계정계 지급 결과를 업무 트랜잭션에 결합해 기록합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 같은 계좌 묶음 송금도 그 안의 지급 지시마다 지급 결과 이력을 같은 트랜잭션에 남기도록 추가했습니다.
 */
package com.woori.wooriduri.settlement.event;

import com.woori.wooriduri.settlement.repository.*;
import java.util.List;
import javax.sql.DataSource;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SettlementEventAspect {
    private final SettlementEventRepository events;
    private final TransactionTemplate bankTransaction;
    private final TransactionTemplate payoutTransaction;

    public SettlementEventAspect(SettlementEventRepository events,
            @Qualifier("bankDataSource") DataSource source, PlatformTransactionManager transactionManager) {
        this.events = events;
        bankTransaction = new TransactionTemplate(new JdbcTransactionManager(source));
        // 계정계와 같은 매니저를 사용하여 이체와 이벤트를 함께 확정하거나 롤백한다.
        payoutTransaction = new TransactionTemplate(transactionManager);
        payoutTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 조회는 제외하고 정산 단계의 저장 메서드만 변경 전후 비교와 같은 트랜잭션으로 실행합니다.
     */
    @Around("""
        execution(public * com.woori.wooriduri.settlement.repository.TradeReconciliationRepository.saveAll(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementRequestRepository.insertRequest(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementRequestRepository.insertPendingItems(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementRequestRepository.reconnect(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository.save*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementCalculationRepository.save*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementCalculationRepository.block*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementScheduleRepository.save*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementScheduleRepository.fail*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementApprovalRepository.approve*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementApprovalRepository.hold*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository.saveDeposit(..))
        || execution(public * com.woori.wooriduri.settlement.repository.PgFundingReconciliationRepository.saveItem(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository.save*(..))
        || execution(public * com.woori.wooriduri.settlement.repository.SettlementPayoutInstructionRepository.insertInstructions(..))
        """)
    public Object recordMutation(ProceedingJoinPoint call) {
        var selection = select(call.getSignature().getDeclaringType().getSimpleName(),
            call.getSignature().getName(), call.getArgs());
        return bankTransaction.execute(tx -> {
            var before = events.snapshot(selection.stage(), selection.ids());
            Object result = proceed(call);
            events.recordChanges(selection.stage(), before, events.snapshot(selection.stage(), selection.ids()));
            return result;
        });
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 지급·명시적 재시도의 확정 결과를 기록하며 이벤트 저장 실패 시 이체도 롤백합니다.
     */
    @Around("""
        execution(public * com.woori.wooriduri.corebank.service.CoreTransferService.execute(..))
        || execution(public * com.woori.wooriduri.corebank.service.CoreTransferService.retry(..))
        """)
    public Object recordTransfer(ProceedingJoinPoint call) {
        return payoutTransaction.execute(tx -> {
            Object result = proceed(call);
            events.recordPayoutResult(Long.parseLong((String) call.getArgs()[2]));
            return result;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 묶음 송금에 담긴 지급 지시마다 확정 결과를 기록하고, 이력 저장이 실패하면 묶음 송금도 함께 되돌립니다.
     */
    @Around("execution(public * com.woori.wooriduri.corebank.service.CoreTransferService.executeBatch(..))")
    public Object recordTransferBatch(ProceedingJoinPoint call) {
        return payoutTransaction.execute(tx -> {
            Object result = proceed(call);
            for (Object id : (List<?>) call.getArgs()[2]) {
                events.recordPayoutResult((Long) id);
            }
            return result;
        });
    }

    private record Selection(SettlementEventStage stage, List<Long> ids) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 명시적으로 지원하는 저장 인자에서 대상 번호만 추출하고 새 미지원 경로는 조용히 누락하지 않습니다.
     */
    private Selection select(String repository, String method, Object[] args) {
        var stage = switch (repository) {
            case "TradeReconciliationRepository" -> SettlementEventStage.TRADE_RECONCILED;
            case "SettlementRequestRepository" -> switch (method) {
                case "insertRequest" -> SettlementEventStage.REQUEST_CREATED;
                case "insertPendingItems" -> SettlementEventStage.ITEM_CREATED;
                default -> SettlementEventStage.CONTRACT_LINKED;
            };
            case "SettlementEligibilityRepository" -> SettlementEventStage.ELIGIBILITY_CHANGED;
            case "SettlementCalculationRepository" -> SettlementEventStage.AMOUNT_CALCULATED;
            case "SettlementScheduleRepository" -> SettlementEventStage.PAYOUT_SCHEDULED;
            case "SettlementApprovalRepository" -> SettlementEventStage.APPROVAL_CHANGED;
            case "SettlementPayoutCheckRepository" -> SettlementEventStage.PAYOUT_CHECK_CHANGED;
            case "SettlementPayoutInstructionRepository" -> SettlementEventStage.PAYOUT_INSTRUCTED;
            case "PgFundingReconciliationRepository" -> method.equals("saveDeposit")
                ? SettlementEventStage.FUNDING_RECONCILED : SettlementEventStage.PG_PAYMENT_RECONCILED;
            default -> throw new IllegalArgumentException("지원하지 않는 정산 이벤트 저장소");
        };
        Object target = method.equals("insertPendingItems") ? args[1] : args[0];
        List<?> values = target instanceof List<?> list ? list : List.of(target);
        return new Selection(stage, values.stream().map(this::id).distinct().sorted().toList());
    }

    private long id(Object value) {
        return switch (value) {
            case Long id -> id;
            case TradeReconciliationRepository.ReconciledTrade row -> row.trade().orderRecordId();
            case SettlementRequestRepository.UnlinkedItem row -> row.id();
            case SettlementEligibilityRepository.Facts row -> row.id();
            case SettlementEligibilityRepository.Update row -> row.facts().id();
            case SettlementCalculationRepository.Update row -> row.id();
            case SettlementCalculationRepository.Block row -> row.id();
            case SettlementScheduleRepository.Input row -> row.id();
            case SettlementScheduleRepository.Update row -> row.input().id();
            case SettlementScheduleRepository.Failure row -> row.id();
            case SettlementApprovalRepository.Approval row -> row.id();
            case SettlementApprovalRepository.Hold row -> row.id();
            case SettlementPayoutCheckRepository.Facts row -> row.id();
            case SettlementPayoutCheckRepository.Update row -> row.facts().id();
            case PgFundingReconciliationRepository.Batch row -> row.id();
            case PgFundingReconciliationRepository.Item row -> row.id();
            default -> throw new IllegalArgumentException("지원하지 않는 정산 이벤트 인자");
        };
    }

    private Object proceed(ProceedingJoinPoint call) {
        try {
            return call.proceed();
        } catch (RuntimeException | Error exception) {
            throw exception;
        } catch (Throwable exception) {
            throw new IllegalStateException("정산 저장 실패", exception);
        }
    }
}
