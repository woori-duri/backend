/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 가능 항목을 재검증해 지시를 만들고 기존 계정계 예약·이체 및 확정 실패 재시도 서비스에 전달합니다. 선택 기준 시각으로 판정합니다.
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
        after=0;
        while (true) {
            var ids=instructions.findPendingAfter(after);
            if (ids.isEmpty()) break;
            for (long id : ids) {
                try {
                    var response=transfers.execute(ACTOR,"settlement-payout-"+id,Long.toString(id));
                    if ("SUCCEEDED".equals(response.status())) paid++;
                    else { failed++;reasons.merge("TRANSFER_"+response.status(),1,Integer::sum); }
                } catch (CoreDepositException error) {
                    // 업무 차단만 집계한다. DB·예상 밖 오류는 전파하고 재실행 시 미완료 지시부터 다시 확인한다.
                    failed++;reasons.merge(error.code(),1,Integer::sum);
                }
            }
            after=ids.getLast();
        }
        return new Result(prepared,created,paid,blocked,failed,Map.copyOf(reasons));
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
