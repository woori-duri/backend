/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 서버 준비 완료 후와 일정 간격마다 미완료 정산을 자동 처리합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 자동 처리를 기본에서 뺐습니다. app.settlement.auto-processing.enabled=true를 직접 넣었을 때만 켜지고,
 *       설정이 없으면 꺼져 있어 정산은 날짜별 정산 버튼으로만 진행됩니다(테스트·서버 기동 중 실제 지급이 나가는 사고 방지).
 */
package com.woori.wooriduri.settlement;

import com.woori.wooriduri.settlement.service.SettlementPipelineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.settlement.auto-processing.enabled", havingValue = "true", matchIfMissing = false)
public class SettlementProcessingScheduler {
    private static final Logger log = LoggerFactory.getLogger(SettlementProcessingScheduler.class);
    private final SettlementPipelineService pipeline;

    public SettlementProcessingScheduler(SettlementPipelineService pipeline) {
        this.pipeline = pipeline;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 기동 시 모의 PG 마감과 대외계 수집 리스너 다음에 기존 미완료 정산을 처리합니다.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(3)
    public void onStartup() {
        run();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 이전 실행 종료 후 기본 60초 간격으로 새 수집 자료와 지급 시각 도래 건을 재확인합니다.
     */
    @Scheduled(fixedDelayString = "${app.settlement.auto-processing.delay-ms:60000}",
        initialDelayString = "${app.settlement.auto-processing.initial-delay-ms:60000}")
    public void onSchedule() {
        run();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 실패를 다음 주기에 재시도하고 기동 자체는 실패시키지 않습니다.
     */
    private void run() {
        try {
            if (!pipeline.processPending()) log.info("정산 자동 처리가 실행 중이라 이번 실행을 건너뜁니다.");
        } catch (RuntimeException exception) {
            log.warn("정산 자동 처리를 중단했습니다. 다음 주기에 미완료 건을 재확인합니다.");
        }
    }
}
