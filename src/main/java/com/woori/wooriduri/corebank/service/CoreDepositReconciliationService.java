/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 은행 단일 트랜잭션 안에서 정산계에 입금 잠금과 대사 확정 경계를 제공합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.util.List;
import javax.sql.DataSource;
import com.woori.wooriduri.corebank.repository.CoreDepositReconciliationRepository;
import com.woori.wooriduri.corebank.repository.CoreDepositReconciliationRepository.Deposit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class CoreDepositReconciliationService {
    private final CoreDepositReconciliationRepository repository;
    private final DataSource source;
    public CoreDepositReconciliationService(CoreDepositReconciliationRepository repository,
            @Qualifier("bankDataSource") DataSource source) { this.repository=repository;this.source=source; }
    private void requireTransaction() {
        if (!TransactionSynchronizationManager.hasResource(source))
            throw new IllegalStateException("입금 대사는 은행 DB 트랜잭션 안에서 실행해야 합니다.");
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 정산계가 검증할 같은 PG·배치의 입금을 잠가 중복 입금을 구별합니다.
     */
    public List<Deposit> lock(String pgId,String batchId) {
        requireTransaction();return repository.lock(pgId,batchId);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 재원 연결과 같은 트랜잭션에서 미사용 입금의 대사 결과를 확정합니다.
     */
    public void complete(long id,long manifestId,boolean matched) {
        requireTransaction();repository.complete(id,manifestId,matched);
    }
}
