/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 옵션이 켜지면 매일 마감 시각과 서버 기동 시에 거래 신규분·미완료 변경, PG 정산명세·송금, 환불 요청·결과·회신을 하루 한 번 차례로 수집합니다.
 */
package com.woori.wooriduri.external;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.woori.wooriduri.external.service.ExternalRefundDeliveryService;
import com.woori.wooriduri.external.service.ExternalRefundImportService;
import com.woori.wooriduri.external.service.ExternalRefundReplyService;
import com.woori.wooriduri.external.service.ExternalTradeCheckpointService;
import com.woori.wooriduri.external.service.ExternalTradeCheckpointService.Stream;
import com.woori.wooriduri.external.service.ExternalTradeImportService;
import com.woori.wooriduri.external.service.MockPgCustomerRefundService;
import com.woori.wooriduri.external.service.PgBatchImportService;
import com.woori.wooriduri.external.service.PgBatchReadinessService;
import com.woori.wooriduri.external.service.PgRemittanceImportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 거래 데이터는 PG 마감(기본 05:00) 뒤 하루 한 번 수집해 정산계가 같은 기준 시점의 데이터로 정산하게 한다.
 * 기동 시 1회 수집 Runner는 수동 실행용으로 유지한다.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.external.auto-import.enabled", havingValue = "true")
public class ExternalImportScheduler {
    private static final Logger log = LoggerFactory.getLogger(ExternalImportScheduler.class);

    private final ExternalTradeImportService trades;
    private final ExternalTradeCheckpointService checkpoints;
    private final PgBatchImportService batches;
    private final PgRemittanceImportService remittances;
    private final PgBatchReadinessService readiness;
    private final ExternalRefundImportService refunds;
    private final ExternalRefundReplyService replies;
    private final ExternalRefundDeliveryService delivery;
    private final MockPgCustomerRefundService mockPgRefund;
    private final boolean mockPgRefundEnabled;

    public ExternalImportScheduler(ExternalTradeImportService trades, ExternalTradeCheckpointService checkpoints,
            PgBatchImportService batches, PgRemittanceImportService remittances, PgBatchReadinessService readiness,
            ExternalRefundImportService refunds, ExternalRefundReplyService replies,
            ExternalRefundDeliveryService delivery, MockPgCustomerRefundService mockPgRefund,
            @Value("${app.external.mock-pg-refund.enabled:false}") boolean mockPgRefundEnabled) {
        this.trades = trades;
        this.checkpoints = checkpoints;
        this.batches = batches;
        this.remittances = remittances;
        this.readiness = readiness;
        this.refunds = refunds;
        this.replies = replies;
        this.delivery = delivery;
        this.mockPgRefund = mockPgRefund;
        this.mockPgRefundEnabled = mockPgRefundEnabled;
    }

    @Scheduled(cron = "${app.external.auto-import.cron:0 10 5 * * *}", zone = "Asia/Seoul")
    public void onSchedule() {
        collect();
    }

    /** 마감 시각에 서버가 꺼져 있었던 경우를 위해 기동 시에도 수집한다. 모의 PG 마감(@Order 1) 뒤에 실행한다. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void onStartup() {
        collect();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 하루 마감 수집 단계를 순서대로 실행하고 단계별 실패를 격리합니다.
     */
    public void collect() {
        // 결제를 명세보다 먼저 수집해 명세 상세가 결제를 찾을 수 있게 한다.
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        step("플랫폼 주문 신규", () -> collectNew(Stream.PLATFORM_ORDER, trades::collectedOrderId,
            after -> trades.collectNewOrders(after, nowUtc)));
        step("PG 결제 신규", () -> collectNew(Stream.PG_PAYMENT, trades::collectedPaymentId,
            after -> trades.collectNewPayments(after, nowUtc)));
        // 신규 수집은 원천 번호 이후만 읽으므로 체크아웃 완료·결제 취소 같은 기존 행 변경은 재확인으로 반영한다.
        step("미완료 주문 재확인", () -> logIfAny("미완료 주문 갱신", trades.recheckOpenOrders()));
        step("미완료 주문 결제 재확인", () -> logIfAny("미완료 주문 결제 갱신", trades.recheckOpenPayments()));
        step("PG 정산명세", () -> {
            var result = batches.collect();
            if (result.applied() + result.rejected() > 0) {
                log.info("마감 수집 PG 정산명세: 반영 {}, 거절 {}", result.applied(), result.rejected());
            }
        });
        step("PG 송금", () -> {
            var result = remittances.collect();
            if (result.rejected() > 0) {
                log.warn("마감 수집 PG 송금: 처리 불가 {}", result.rejected());
            }
        });
        // 환불은 원결제·주문과 송금 반영 여부를 참조하므로 거래·송금 수집 뒤에 처리한다.
        step("환불 요청", refunds::collectRequests);
        step("환불 결과", refunds::collectResults);
        step("환불 회신 생성", replies::enqueue);
        step("환불 회신 전달", () -> {
            var result = delivery.deliver();
            if (result.retry() > 0) {
                log.warn("마감 수집 환불 회신: 수신 확인 {}, 재시도 {}", result.acknowledged(), result.retry());
            }
        });
        if (mockPgRefundEnabled) {
            // 시연 옵션을 켠 경우에만 PG의 고객 환불 결과를 모의 생성하고 같은 실행에서 다시 수집한다.
            step("모의 PG 고객 환불", () -> {
                mockPgRefund.generateResults();
                refunds.collectResults();
            });
        }
        step("정산 가능 배치 확인", () -> log.info("마감 수집 완료. 정산 가능 PG 배치 {}건",
            readiness.findReadyBatches().size()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 저장된 수집 위치 이후의 신규 원천만 수집하고, 위치가 없으면 은행에 이미 수집된 최대 원천 번호부터 시작합니다.
     */
    private void collectNew(Stream stream, java.util.function.LongSupplier collected,
            java.util.function.LongUnaryOperator collector) {
        // 최초 실행은 은행 대외계에 이미 수집된 위치부터 시작한다. 은행 DB가 초기화되었으면 0부터 전체를 다시 수집한다.
        long after = checkpoints.loadOrInitialize(stream, collected);
        long next = collector.applyAsLong(after);
        if (next > after) {
            checkpoints.advance(stream, next);
            log.info("마감 수집 {}: 수집 위치 {} → {}", stream, after, next);
        }
    }

    private void logIfAny(String name, int count) {
        if (count > 0) {
            log.info("마감 수집 {}: {}건", name, count);
        }
    }

    private void step(String name, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            // 한 단계가 실패해도 다음 단계는 계속 실행한다. 실패한 단계의 위치는 옮기지 않아 다음 실행에서 다시 시도한다.
            log.error("마감 수집 단계 실패: {}", name, exception);
        }
    }
}
