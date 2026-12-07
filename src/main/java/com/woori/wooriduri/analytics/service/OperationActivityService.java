/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 정산 운영 실시간 처리 로그용으로 PG 마감·대외계 수집·계정계 입금·정산 단계·계좌별 묶음 송금·건별 원장·환불의 누적 건수와 금액을 한국어 항목으로 묶어 돌려주고, 정산 이력 중 ④ 지급 단계에서 생기는 입금 대사·지급 점검·지급 지시는 지급으로 분류합니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.analytics.dto.OperationActivityResponse;
import com.woori.wooriduri.analytics.dto.OperationActivityResponse.Metric;
import com.woori.wooriduri.analytics.repository.OperationActivityRepository;
import com.woori.wooriduri.analytics.repository.OperationActivityRepository.Row;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class OperationActivityService {
    private static final Logger log = LoggerFactory.getLogger(OperationActivityService.class);

    private static final Map<String, String> PG_OUTBOX = Map.of(
            "PG_DEPOSIT", "PG 정산명세 전문 생성",
            "PG_REMITTANCE_COMPLETED", "PG 송금 완료 전문 생성",
            "REFUND_REMITTANCE_EXCLUDED", "미송금 환불 확정 전문 생성",
            "REFUND_RESULT", "고객 환불 결과 전문 생성");
    private static final Map<String, String> PG_FUND = Map.of(
            "PAYMENT_CAPTURED", "PG 재원 계좌 결제 대금 입금",
            "BANK_REMITTANCE", "PG → 은행 송금");
    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("IN:PLATFORM_ORDER", "플랫폼 주문 수집"),
            Map.entry("IN:PG_PAYMENT", "PG 결제 수집"),
            Map.entry("IN:PG_DEPOSIT", "PG 정산명세 수집"),
            Map.entry("IN:PG_REMITTANCE_COMPLETED", "PG 송금 완료 수집"),
            Map.entry("IN:PLATFORM_REFUND", "플랫폼 환불 요청 수집"),
            Map.entry("IN:REFUND_REMITTANCE_EXCLUDED", "미송금 환불 확정 수집"),
            Map.entry("IN:REFUND_RESULT", "고객 환불 결과 수집"),
            Map.entry("OUT:REFUND_HOLD_RESULT", "플랫폼에 환불 처리 결과 회신"));
    private static final Map<String, String> EVENTS = Map.ofEntries(
            Map.entry("TRADE_RECONCILED", "거래 대사(주문↔결제)"),
            Map.entry("REQUEST_CREATED", "정산 요청 생성"),
            Map.entry("ITEM_CREATED", "판매자 정산 항목 생성"),
            Map.entry("ELIGIBILITY_CHANGED", "정산 자격 판정"),
            Map.entry("AMOUNT_CALCULATED", "수수료·정산액 계산"),
            Map.entry("PAYOUT_SCHEDULED", "지급일 확정"),
            Map.entry("APPROVAL_CHANGED", "자동 승인 처리"),
            Map.entry("FUNDING_RECONCILED", "입금 대사(명세↔입금)"),
            Map.entry("PG_PAYMENT_RECONCILED", "결제별 입금 귀속"),
            Map.entry("PAYOUT_CHECK_CHANGED", "지급 점검"),
            Map.entry("PAYOUT_INSTRUCTED", "지급 지시 생성"));
    /** 정산 이력 중 ③ 정산이 아니라 ④ 지급 단계에서 생기는 항목. */
    private static final Set<String> PAYOUT_STEP_EVENTS = Set.of(
            "FUNDING_RECONCILED", "PG_PAYMENT_RECONCILED", "PAYOUT_CHECK_CHANGED", "PAYOUT_INSTRUCTED");
    private static final Map<String, String> RECONCILIATION = Map.of(
            "MATCHED", "입금 대사 일치",
            "MISMATCH", "입금 대사 불일치");
    private static final Map<String, String> TRANSFERS = Map.of(
            "MERCHANT", "입점사 지급 건별 원장 기록",
            "PLATFORM", "플랫폼 수수료 건별 원장 기록");
    private static final Map<String, String> BATCHES = Map.of(
            "MERCHANT", "입점사 계좌로 묶음 송금",
            "PLATFORM", "플랫폼 계좌로 수수료 묶음 송금");
    private static final Map<String, String> REFUNDS = Map.of(
            "REQUESTED", "환불 요청 접수",
            "HELD", "환불 보류",
            "APPROVED", "환불 승인",
            "BANK_RETURNED", "은행 재원에서 PG로 반환",
            "COMPLETED", "고객 환불 완료",
            "REJECTED", "환불 거절");

    private final OperationActivityRepository repository;

    public OperationActivityService(OperationActivityRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 처리 항목별 누적 건수·금액을 모읍니다. 한 DB 조회가 실패해도 그 묶음만 빼고 나머지는 돌려줘 화면 로그가 멈추지 않게 합니다.
     */
    public OperationActivityResponse snapshot() {
        Instant observedAt = Instant.now();
        List<Metric> metrics = new ArrayList<>();
        add(metrics, "PG", "pg-outbox", PG_OUTBOX, repository::pgOutbox);
        add(metrics, "PG", "pg-fund", PG_FUND, repository::pgFund);
        add(metrics, "수집", "message", MESSAGES, repository::interfaceMessages);
        add(metrics, "입금", "deposit", Map.of(), repository::deposits);
        add(metrics, type -> PAYOUT_STEP_EVENTS.contains(type) ? "지급" : "정산", "event", EVENTS,
                repository::settlementEvents);
        add(metrics, "지급", "reconcile", RECONCILIATION, repository::depositReconciliations);
        add(metrics, "지급", "batch", BATCHES, repository::transferBatches);
        add(metrics, "지급", "transfer", TRANSFERS, repository::transfers);
        add(metrics, "지급", "transfer-failed", Map.of("FAILED", "송금 실패"), repository::failedTransfers);
        add(metrics, "환불", "return", Map.of("RETURNED", "계정계 반환 완료"), repository::bankReturns);
        add(metrics, "환불", "refund", REFUNDS, repository::refunds);
        return new OperationActivityResponse(observedAt, metrics);
    }

    private static void add(List<Metric> metrics, String group, String prefix, Map<String, String> labels,
                            Supplier<List<Row>> query) {
        add(metrics, type -> group, prefix, labels, query);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 조회한 행마다 항목 이름을 붙이고, 행의 종류에 따라 처리 단계(정산·지급 등)를 정해 로그 항목으로 담습니다.
     */
    private static void add(List<Metric> metrics, Function<String, String> group, String prefix,
                            Map<String, String> labels, Supplier<List<Row>> query) {
        List<Row> rows;
        try {
            rows = query.get();
        } catch (RuntimeException e) {
            // 오류 원문에 접속 정보가 섞일 수 있어 묶음 이름과 오류 종류만 남깁니다.
            log.warn("실시간 처리 로그 조회 실패: {} ({})", prefix, e.getClass().getSimpleName());
            return;
        }
        for (Row row : rows) {
            // 재원 계좌 예금주는 "모의 재원 누리항공"처럼 붙은 말이 있어 플랫폼 이름만 남깁니다.
            // 수집 단계의 입금은 PG 송금 완료 전문을 계정계에 반영한 것이고, 재원 대사 전이라 아직 지급에 쓰지 않습니다.
            String label = row.name() != null
                    ? row.name().replaceFirst("^모의 재원\\s*", "") + " PG 송금 입금 반영(대사 전)"
                    : labels.getOrDefault(row.type(), row.type());
            String key = prefix + ":" + row.type() + (row.name() == null ? "" : ":" + row.name());
            metrics.add(new Metric(key, group.apply(row.type()), label, row.count(),
                    row.amount() == null ? null : row.amount().toPlainString()));
        }
    }
}
