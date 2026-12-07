/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 가능 항목을 재검증해 지시를 만들고 기존 계정계 예약·이체 및 확정 실패 재시도 서비스에 전달합니다. 선택 기준 시각으로 판정합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 지급 지시 이체를 같은 출금·수취 계좌끼리 묶어 계정계에 한 번에 송금하도록 바꿨습니다(건별 이체·원장 기록은 유지).
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferRetryRequest;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreTransferService;
import com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository;
import com.woori.wooriduri.settlement.repository.SettlementPayoutInstructionRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class SettlementPayoutDispatchService {
    private static final String ACTOR="settlement-batch";
    private final SettlementPayoutInstructionRepository instructions;
    private final SettlementPayoutCheckRepository checks;
    private final CoreTransferService transfers;
    private final TransactionTemplate preparation;
    private final ObjectMapper json;

    @Autowired
    public SettlementPayoutDispatchService(SettlementPayoutInstructionRepository instructions,
            SettlementPayoutCheckRepository checks,CoreTransferService transfers,
            @Qualifier("bankDataSource") DataSource source,ObjectMapper json) {
        this(instructions,checks,transfers,new TransactionTemplate(new JdbcTransactionManager(source)),json);
        preparation.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    SettlementPayoutDispatchService(SettlementPayoutInstructionRepository instructions,
            SettlementPayoutCheckRepository checks,CoreTransferService transfers,TransactionTemplate preparation,ObjectMapper json) {
        this.instructions=instructions;this.checks=checks;this.transfers=transfers;this.preparation=preparation;this.json=json;
    }
    public record Result(int preparedItems,int createdInstructions,int paidInstructions,int blockedItems,
                         int failedInstructions,Map<String,Integer> reasons) {}
    private record Prepared(int instructions,String reason) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지시 생성 트랜잭션과 계정계 이체를 분리하고 지시별 고정 요청 키로 중단 후 재실행을 보호합니다.
     */
    public Result dispatchPayable() {
        return dispatchPayable(LocalDateTime.now(ZoneOffset.UTC));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 전달받은 UTC 기준 시각으로 정산·지급 조건을 판단하고 처리 기록은 실제 시각으로 저장합니다.
     */
    public Result dispatchPayable(LocalDateTime asOf) {
        int prepared=0,created=0,paid=0,blocked=0,failed=0;
        var reasons=new TreeMap<String,Integer>();
        long after=0;
        while (true) {
            var ids=instructions.findPayableAfter(after);
            if (ids.isEmpty()) break;
            for (long id : ids) {
                var result=preparation.execute(tx -> prepare(id,asOf));
                if (result==null) throw new IllegalStateException("지급 지시 생성 결과 없음");
                if (result.reason()!=null) { blocked++;reasons.merge(result.reason(),1,Integer::sum); }
                else { prepared++;created+=result.instructions(); }
            }
            after=ids.getLast();
        }
        for (var group : instructions.findPendingGroups()) {
            int[] counts=transferGroup(group,reasons);
            paid+=counts[0];failed+=counts[1];
        }
        return new Result(prepared,created,paid,blocked,failed,Map.copyOf(reasons));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 같은 계좌로 가는 지급 지시를 한 번에 송금하고, 그중 한 건이라도 업무상 막히면 묶음을 되돌린 뒤 한 건씩 다시 보내 막힌 건만 남깁니다. 돌려주는 값은 [지급, 실패] 건수입니다.
     */
    private int[] transferGroup(List<Long> ids,Map<String,Integer> reasons) {
        try {
            var batch=transfers.executeBatch(ACTOR,"settlement-payout-",ids);
            return new int[] {batch.paidCount(),0};
        } catch (CoreDepositException error) {
            if (ids.size()==1) { reasons.merge(error.code(),1,Integer::sum); return new int[] {0,1}; }
        }
        int paid=0,failed=0;
        for (long id : ids) {
            try {
                // 한 건짜리 묶음으로 보낸다. 성공하면 묶음 송금 1건, 막히면 그 건만 실패로 센다.
                paid+=transfers.executeBatch(ACTOR,"settlement-payout-",List.of(id)).paidCount();
            } catch (CoreDepositException error) {
                // 업무 차단만 집계한다. DB·예상 밖 오류는 전파하고 재실행 시 미완료 지시부터 다시 확인한다.
                failed++;reasons.merge(error.code(),1,Integer::sum);
            }
        }
        return new int[] {paid,failed};
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 후 바뀐 연결과 최신 지급 조건을 다시 확인하고 양쪽 지급 지시를 한 트랜잭션에 생성합니다.
     */
    private Prepared prepare(long itemId, LocalDateTime asOf) {
        var targets=instructions.findTargets(itemId).orElse(null);
        if (targets==null || !instructions.lockTargets(targets)) return new Prepared(0,"PAYOUT_TARGET_UNAVAILABLE");
        var facts=checks.findAllLocked(List.of(itemId),asOf).stream().findFirst().orElse(null);
        if (facts==null || !targets.equals(instructions.findTargets(itemId).orElse(null)))
            return new Prepared(0,"PAYOUT_TARGET_CHANGED");
        var decision=SettlementPayoutCheckService.decide(facts);
        if (facts.payoutDate()==null || facts.sellerAmount()==null) return new Prepared(0,"PAYOUT_DATA_MISSING");
        checks.saveAll(List.of(new SettlementPayoutCheckRepository.Update(facts,decision.status(),decision.fund(),decision.seller(),
            decision.duplicate(),decision.hold(),decision.available(),json.writeValueAsString(decision.reasons()),
            json.writeValueAsString(Map.of("facts",facts,"result",decision)),LocalDateTime.now(ZoneOffset.UTC))));
        if (!"PAYABLE".equals(decision.status())) return new Prepared(0,decision.reasons().isEmpty()?decision.status():decision.reasons().getFirst());
        int expected=facts.platformAmount().signum()>0?2:1;
        int inserted=instructions.insertInstructions(itemId,asOf);
        if (inserted!=expected) throw new IllegalStateException("지급 지시 수 불일치: 묶음 롤백");
        return new Prepared(inserted,null);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 운영자가 확인한 확정 실패 지시만 계정계의 원래 금액·계좌 검증을 거쳐 명시적으로 재시도합니다.
     */
    public CoreTransferResponse retryInstruction(long payoutId,String operationKey,String reason) {
        return transfers.retry(ACTOR,operationKey,Long.toString(payoutId),new CoreTransferRetryRequest(reason,"FAILED"));
    }
}
