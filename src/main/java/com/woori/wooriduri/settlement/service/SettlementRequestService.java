/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 일일 정산 요청 생성과 계약 미연결 보류 항목의 안전한 재연결을 처리합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementRequestRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettlementRequestService {
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private final SettlementRequestRepository repository;
    private final TransactionTemplate transaction;

    @Autowired
    public SettlementRequestService(SettlementRequestRepository repository,
            @Qualifier("bankDataSource") DataSource bankDataSource) {
        this(repository, new TransactionTemplate(new JdbcTransactionManager(bankDataSource)));
    }

    SettlementRequestService(SettlementRequestRepository repository, TransactionTemplate transaction) {
        this.repository = repository;
        this.transaction = transaction;
    }

    public record Result(int requests, int items) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 계약 미연결 항목을 재심사로 복구하고 한국 날짜의 플랫폼별 신규 정산 항목을 생성합니다.
     */
    public Result createDailyRequests() {
        reconnectMissingContracts();
        return createDailyRequests(LocalDate.now(KOREA));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 지정한 한국 날짜의 플랫폼별 일일 정산 요청을 생성합니다.
     */
    public Result createDailyRequests(LocalDate date) {
        String reference = "AUTO-" + date.toString().replace("-", "");
        int requests = 0;
        int items = 0;
        for (long platformId : repository.findCandidatePlatformIds()) {
            var created = transaction.execute(status -> createForPlatform(platformId, reference, status));
            if (created != null) {
                requests += created.requests();
                items += created.items();
            }
        }
        return new Result(requests, items);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 플랫폼 잠금 아래 요청 상태만 확인하여 일일 요청과 대기 항목을 함께 반영합니다.
     */
    private Result createForPlatform(long platformId, String reference, TransactionStatus transactionStatus) {
        if (!repository.lockPlatform(platformId)) {
            return new Result(0, 0);
        }
        var existing = repository.findRequest(platformId, reference);
        // 이전 명세: existing.messageId() != null도 검사했으나 해당 컬럼은 제거되었다.
        if (existing != null && !"PROCESSING".equals(existing.status())) {
            return new Result(0, 0);
        }
        boolean newRequest = existing == null;
        long requestId = newRequest ? repository.insertRequest(platformId, reference) : existing.requestId();
        int items = repository.insertPendingItems(platformId, requestId);
        if (items == 0 && newRequest) {
            transactionStatus.setRollbackOnly();
            return new Result(0, 0);
        }
        return new Result(newRequest ? 1 : 0, items);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 플랫폼 잠금과 백 건 단위 트랜잭션에서 단일 승인 계약만 연결하고 기존 계약·승인·지급 건은 보존합니다.
     */
    public int reconnectMissingContracts() {
        int recovered=0;
        for (long platformId:repository.findRecoveryPlatformIds()) {
            long after=0;
            while (true) {
                long cursor=after;
                var page=transaction.execute(tx->{
                    if (!repository.lockPlatform(platformId)) return new RecoveryPage(0,0);
                    var items=repository.lockRecoverable(platformId,cursor);
                    int count=0;
                    for (var item:items) {
                        var contracts=repository.lockApprovedContracts(platformId,item.merchantId());
                        if (contracts.size()==1 && contracts.getFirst().valid())
                            count+=repository.reconnect(item,contracts.getFirst());
                    }
                    return new RecoveryPage(items.isEmpty()?0:items.getLast().id(),count);
                });
                if (page==null || page.lastId()==0) break;
                recovered+=page.count();after=page.lastId();
            }
        }
        return recovered;
    }
    private record RecoveryPage(long lastId,int count) {}

}
