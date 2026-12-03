/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 완료·미취소 거래를 플랫폼별 일일 정산 요청과 심사 대기 항목으로 묶습니다.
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
     * 날짜: 2026-12-02
     * 기능: 한국 날짜의 플랫폼별 요청을 중복 생성하지 않고 새 정산 항목만 추가합니다.
     */
    public Result createDailyRequests() {
        return createDailyRequests(LocalDate.now(KOREA));
    }

    Result createDailyRequests(LocalDate date) {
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
}
