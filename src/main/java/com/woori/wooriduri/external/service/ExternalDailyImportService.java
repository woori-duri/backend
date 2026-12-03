/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 지정한 기준 시각으로 거래 신규분·미완료 변경, PG 정산명세·송금, 환불 요청·결과·회신을 차례로 수집하고 단계별 결과를 돌려줍니다.
 */
package com.woori.wooriduri.external.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.woori.wooriduri.external.dto.CollectStepResponse;
import com.woori.wooriduri.external.dto.ExternalCollectResponse;
import com.woori.wooriduri.external.service.ExternalTradeCheckpointService.Stream;
import com.woori.wooriduri.external.service.ExternalTradeImportService.NewCollection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 매일 마감 스케줄과 시연 화면의 수집 버튼이 같은 메서드를 호출한다. */
@Service
public class ExternalDailyImportService {
    private static final Logger log = LoggerFactory.getLogger(ExternalDailyImportService.class);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");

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
    private final ReentrantLock running = new ReentrantLock();

    public ExternalDailyImportService(ExternalTradeImportService trades, ExternalTradeCheckpointService checkpoints,
            PgBatchImportService batches, PgRemittanceImportService remittances, PgBatchReadinessService readiness,
            ExternalRefundImportService refunds, ExternalRefundReplyService replies,
            ExternalRefundDeliveryService delivery, MockPgCustomerRefundService mockPgRefund,
            @Value("${app.external.mock-pg-refund.enabled:${app.demo.enabled:false}}") boolean mockPgRefundEnabled) {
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

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 한국 시간 기준 시각으로 마감 수집 단계를 순서대로 실행하고, 이미 실행 중이면 새 실행을 거절합니다.
     */
    public ExternalCollectResponse collect(LocalDateTime asOfKst) {
        if (!running.tryLock()) {
            throw new ExternalJobBusyException("대외계 마감 수집");
        }
        try {
            // 원천 시각은 UTC로 저장되어 있으므로 기준 시각도 UTC로 바꿔 미래 거래를 걸러낸다.
            LocalDateTime nowUtc = asOfKst.atZone(BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            List<CollectStepResponse> steps = new ArrayList<>();
            // 결제를 명세보다 먼저 수집해 명세 상세가 결제를 찾을 수 있게 한다.
            steps.add(step("ORDER_NEW", () -> collectNew("ORDER_NEW", Stream.PLATFORM_ORDER, trades::collectedOrderId,
                after -> trades.collectNewOrders(after, nowUtc))));
            steps.add(step("PAYMENT_NEW", () -> collectNew("PAYMENT_NEW", Stream.PG_PAYMENT, trades::collectedPaymentId,
                after -> trades.collectNewPayments(after, nowUtc))));
            // 신규 수집은 원천 번호 이후만 읽으므로 체크아웃 완료·결제 취소 같은 기존 행 변경은 재확인으로 반영한다.
            steps.add(step("ORDER_RECHECK", () -> CollectStepResponse.ok("ORDER_RECHECK",
                (long) trades.recheckOpenOrders(), "미완료 주문 변경 반영")));
            steps.add(step("PAYMENT_RECHECK", () -> CollectStepResponse.ok("PAYMENT_RECHECK",
                (long) trades.recheckOpenPayments(), "미완료 주문 결제 변경 반영")));
            steps.add(step("PG_STATEMENT", () -> {
                var result = batches.collect();
                return CollectStepResponse.ok("PG_STATEMENT", (long) result.applied(),
                    "반영 " + result.applied() + ", 거절 " + result.rejected());
            }));
            steps.add(step("PG_REMITTANCE", () -> {
                var result = remittances.collect();
                return CollectStepResponse.ok("PG_REMITTANCE", (long) result.accepted(),
                    "계정계 입금 접수(재수집 포함) " + result.accepted() + ", 처리 불가 " + result.rejected());
            }));
            // 환불은 원결제·주문과 송금 반영 여부를 참조하므로 거래·송금 수집 뒤에 처리한다.
            steps.add(step("REFUND_REQUEST", () -> { refunds.collectRequests(nowUtc); return CollectStepResponse.ok("REFUND_REQUEST", null, "취소 요청 수집"); }));
            steps.add(step("REFUND_RESULT", () -> { refunds.collectResults(); return CollectStepResponse.ok("REFUND_RESULT", null, "환불 결과 수집"); }));
            steps.add(step("REFUND_REPLY", () -> { replies.enqueue(); return CollectStepResponse.ok("REFUND_REPLY", null, "환불 회신 생성"); }));
            steps.add(step("REFUND_DELIVERY", () -> {
                var result = delivery.deliver();
                return CollectStepResponse.ok("REFUND_DELIVERY", (long) result.acknowledged(),
                    "수신 확인 " + result.acknowledged() + ", 재시도 " + result.retry());
            }));
            if (mockPgRefundEnabled) {
                // 시연 옵션을 켠 경우에만 PG의 고객 환불 결과를 모의 생성하고 같은 실행에서 다시 수집한다.
                steps.add(step("MOCK_PG_REFUND", () -> {
                    mockPgRefund.generateResults();
                    refunds.collectResults();
                    return CollectStepResponse.ok("MOCK_PG_REFUND", null, "모의 PG 고객 환불 결과 생성");
                }));
            }
            Integer ready = readyBatches();
            log.info("마감 수집 완료 (기준 {}). 정산 가능 PG 배치 {}건", asOfKst, ready);
            return new ExternalCollectResponse(asOfKst, steps, ready);
        } finally {
            running.unlock();
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 저장된 수집 위치 이후의 신규 원천만 수집하고, 위치가 없으면 은행에 이미 수집된 최대 원천 번호부터 시작합니다.
     */
    private CollectStepResponse collectNew(String name, Stream stream, LongSupplier collected, CollectFn collector) {
        // 최초 실행은 은행 대외계에 이미 수집된 위치부터 시작한다. 은행 DB가 초기화되었으면 0부터 전체를 다시 수집한다.
        long after = checkpoints.loadOrInitialize(stream, collected);
        NewCollection result = collector.collect(after);
        if (result.next() > after) {
            checkpoints.advance(stream, result.next());
            log.info("마감 수집 {}: 수집 위치 {} → {}, 반영 {}", stream, after, result.next(), result.applied());
        }
        return CollectStepResponse.ok(name, result.applied(), "수집 위치 " + after + " → " + Math.max(after, result.next()));
    }

    private Integer readyBatches() {
        try {
            return readiness.findReadyBatches().size();
        } catch (RuntimeException exception) {
            log.error("정산 가능 배치 조회 실패", exception);
            return null;
        }
    }

    private CollectStepResponse step(String name, Supplier<CollectStepResponse> action) {
        try {
            return action.get();
        } catch (RuntimeException exception) {
            // 한 단계가 실패해도 다음 단계는 계속 실행한다. 실패한 단계의 위치는 옮기지 않아 다음 실행에서 다시 시도한다.
            log.error("마감 수집 단계 실패: {}", name, exception);
            return CollectStepResponse.failed(name);
        }
    }

    @FunctionalInterface
    interface CollectFn {
        NewCollection collect(long after);
    }
}
