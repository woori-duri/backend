/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 실제 은행 DB에서 모든 이벤트 단계의 허용 필드 조회 SQL을 검증합니다.
 */
package com.woori.wooriduri.settlement.event;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"app.settlement.auto-processing.enabled=false",
    "app.external.auto-import.enabled=false", "app.external.mock-pg-settlement.scheduled=false"})
class SettlementEventSchemaIntegrationTest {
    @Autowired SettlementEventRepository events;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("bankJdbcTemplate")
    org.springframework.jdbc.core.JdbcTemplate bank;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("bankDataSource")
    javax.sql.DataSource source;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 없는 대상 ID로 전체 단계의 스키마 호환성을 확인하며 업무 데이터는 변경하지 않습니다.
     */
    @Test void allStageSnapshotsMatchCurrentSchema() {
        for (var stage : SettlementEventStage.values()) {
            assertTrue(events.snapshot(stage, List.of(-1L)).isEmpty(), stage.name());
        }
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 이벤트 저장이 실패하면 같은 트랜잭션의 요청 생성도 남지 않도록 검증합니다.
     */
    @Test void eventWriteFailureRollsBackBusinessMutation() {
        long platform=bank.queryForObject("SELECT MIN(platform_id) FROM bank_settlement_db.platform",Long.class);
        String reference="EVENT-ROLLBACK-"+java.util.UUID.randomUUID();
        var failing=org.mockito.Mockito.spy(new SettlementEventRepository(bank,new tools.jackson.databind.ObjectMapper()));
        org.mockito.Mockito.doThrow(new IllegalStateException("test event storage failure"))
            .when(failing).recordChanges(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyMap(),org.mockito.ArgumentMatchers.anyMap());
        var factory=new org.springframework.aop.aspectj.annotation.AspectJProxyFactory(
            new com.woori.wooriduri.settlement.repository.SettlementRequestRepository(bank));
        factory.addAspect(new SettlementEventAspect(failing,source,transactions));
        com.woori.wooriduri.settlement.repository.SettlementRequestRepository repository=factory.getProxy();
        assertThrows(IllegalStateException.class,()->repository.insertRequest(platform,reference));
        assertEquals(0,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_request WHERE platform_id=? AND external_request_id=?",Integer.class,platform,reference));
    }

}
