/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 은행 DB의 주문과 PG 결제의 식별자·금액·상태를 페이지 단위로 대사합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.TradeReconciliationRepository;
import com.woori.wooriduri.settlement.repository.TradeReconciliationRepository.ReconciledTrade;
import com.woori.wooriduri.settlement.repository.TradeReconciliationRepository.Trade;
import java.util.ArrayList;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class TradeReconciliationService {
    private static final int PAGE_SIZE = 250;
    private final TradeReconciliationRepository repository;
    private final TransactionTemplate transaction;

    public TradeReconciliationService(TradeReconciliationRepository repository,
                                      @Qualifier("bankDataSource") DataSource bankDataSource) {
        this.repository = repository;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
    }

    public record Result(long matched, long waitingData, long mismatched, long orphanPayments) {}
    record Decision(String status, String reason, Long paymentRecordId) {}
    private record Page(long lastOrderRecordId, int size, long matched, long waitingData, long mismatched) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 전체 주문을 페이지별로 대사하고 재실행 시 주문별 기존 결과를 갱신합니다.
     */
    public Result reconcile() {
        long after = 0;
        long matched = 0;
        long waiting = 0;
        long mismatched = 0;
        while (true) {
            long cursor = after;
            Page page = transaction.execute(status -> reconcilePage(cursor));
            if (page == null || page.size() == 0) {
                break;
            }
            matched += page.matched();
            waiting += page.waitingData();
            mismatched += page.mismatched();
            after = page.lastOrderRecordId();
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        return new Result(matched, waiting, mismatched, repository.countOrphanPayments());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 한 페이지의 대사 판정을 모아 같은 은행 DB 트랜잭션에서 일괄 저장합니다.
     */
    private Page reconcilePage(long after) {
        var trades = repository.findAfter(after, PAGE_SIZE);
        var results = new ArrayList<ReconciledTrade>(trades.size());
        long matched = 0;
        long waiting = 0;
        long mismatched = 0;
        for (Trade trade : trades) {
            Decision decision = decide(trade);
            results.add(new ReconciledTrade(trade, decision.paymentRecordId(), decision.status(), decision.reason()));
            switch (decision.status()) {
                case "MATCHED" -> matched++;
                case "WAITING_DATA" -> waiting++;
                default -> mismatched++;
            }
        }
        repository.saveAll(results);
        return new Page(trades.isEmpty() ? after : trades.getLast().orderRecordId(),
            trades.size(), matched, waiting, mismatched);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-01
     * 기능: 결제 참조의 유일성, 거래 식별자, 통화, 상태와 금액을 비교해 대사 상태를 결정합니다.
     */
    static Decision decide(Trade trade) {
        if (trade.expectedPaymentId() == null || trade.expectedPaymentId().isBlank()) {
            return new Decision("WAITING_DATA", "PAYMENT_REFERENCE_MISSING", null);
        }
        if (trade.paymentReferenceCount() > 1) {
            return new Decision("MISMATCHED", "PAYMENT_REFERENCED_BY_MULTIPLE_ORDERS", null);
        }
        if (trade.paymentRecordId() == null) {
            return new Decision("WAITING_DATA", "PAYMENT_NOT_RECEIVED", null);
        }
        long paymentId = trade.paymentRecordId();
        if (!trade.platformId().equals(trade.paymentPlatformId())
            || !trade.orderId().equals(trade.paymentOrderId())) {
            return new Decision("MISMATCHED", "TRADE_IDENTITY_MISMATCH", paymentId);
        }
        if (!"KRW".equals(trade.orderCurrency()) || !"KRW".equals(trade.paymentCurrency())) {
            return new Decision("MISMATCHED", "CURRENCY_MISMATCH", paymentId);
        }
        boolean canceled = "CANCELED".equals(trade.orderStatus())
            && "CONFIRMED".equals(trade.cancelStatus())
            && "CANCELED".equals(trade.paymentStatus());
        boolean active = ("PAID".equals(trade.orderStatus()) || "COMPLETED".equals(trade.orderStatus()))
            && !"CONFIRMED".equals(trade.cancelStatus())
            && "APPROVED".equals(trade.paymentStatus());
        if (!canceled && !active) {
            return new Decision("MISMATCHED", "TRADE_STATUS_MISMATCH", paymentId);
        }
        if (trade.orderAmount().compareTo(trade.paymentAmount()) != 0) {
            return new Decision("MISMATCHED", "PAYMENT_AMOUNT_MISMATCH", paymentId);
        }
        if (trade.orderCanceledAmount().compareTo(trade.paymentCanceledAmount()) != 0) {
            return new Decision("MISMATCHED", "CANCELED_AMOUNT_MISMATCH", paymentId);
        }
        return new Decision("MATCHED", null, paymentId);
    }
}
