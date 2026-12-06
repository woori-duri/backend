/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 로그인한 입점사 것만 모아 정산 예정·내역(상태별 건수와 주문별 계산 내역), 지급일별 정산 명세서, 지급 계좌 정보를 만들어 돌려줍니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.analytics.dto.MerchantAccountResponse;
import com.woori.wooriduri.analytics.dto.MerchantSettlementListResponse;
import com.woori.wooriduri.analytics.dto.MerchantStatementListResponse;
import com.woori.wooriduri.analytics.dto.PlatformStatementItemsResponse;
import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.analytics.repository.PlatformViewRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MerchantViewService {
    private static final int MAX_PAGE_SIZE = 50;
    /** 정산 예정·내역 화면의 상태 순서. Row.status 값과 같습니다. */
    private static final List<String> STATUSES = List.of("PAID", "DUE", "PENDING", "WAITING_USAGE", "HELD");

    private final DashboardRepository dashboard;
    private final PlatformViewRepository repository;
    private final ParticipantDashboardService participant;
    private final BusinessCalendarService calendar;

    public MerchantViewService(DashboardRepository dashboard, PlatformViewRepository repository,
                               ParticipantDashboardService participant, BusinessCalendarService calendar) {
        this.dashboard = dashboard;
        this.repository = repository;
        this.participant = participant;
        this.calendar = calendar;
    }

    private record Scope(DashboardRepository.Merchant merchant, DashboardRepository.Platform platform) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 입점사 주문(q가 있으면 주문번호에 q가 들어간 것만)의 상태별 건수·금액을 세고, 고른 상태(ALL이면 전체)의 주문별 정산 계산 내역을 최근 주문 순으로 한 페이지 돌려줍니다.
     */
    public MerchantSettlementListResponse settlements(Long merchantId, String status, int page, int size) {
        return settlements(merchantId, status, null, page, size);
    }

    public MerchantSettlementListResponse settlements(Long merchantId, String status, String q, int page, int size) {
        var scope = scope(merchantId);
        checkPage(page, size);
        if (!"ALL".equals(status) && !STATUSES.contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status를 확인해 주세요.");
        }
        String keyword = q == null ? "" : q.strip().toLowerCase(java.util.Locale.ROOT);
        var rows = participant.merchantSettlements(scope.platform().platformId(), scope.merchant().merchantId()).stream()
            .filter(r -> keyword.isEmpty() || r.orderId().toLowerCase(java.util.Locale.ROOT).contains(keyword))
            .toList();
        var counts = new ArrayList<MerchantSettlementListResponse.StatusCount>();
        counts.add(count("ALL", rows));
        for (String s : STATUSES) counts.add(count(s, rows.stream().filter(r -> s.equals(r.status())).toList()));
        var chosen = "ALL".equals(status) ? rows : rows.stream().filter(r -> status.equals(r.status())).toList();
        var items = chosen.stream().skip((long) page * size).limit(size).toList();
        return new MerchantSettlementListResponse(scope.merchant().name(), scope.platform().name(), status, counts,
            items, page, size, chosen.size(), calendar.now());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 업무일마다 그날 지급 처리 구간에 송금이 끝난 이 입점사 정산을 모아 명세(매출·할인·PG 수수료·플랫폼 수수료·판매대금)를 만듭니다. 지급이 없던 날은 뺍니다.
     */
    public MerchantStatementListResponse statements(Long merchantId) {
        var scope = scope(merchantId);
        long id = scope.merchant().merchantId();
        var statements = new ArrayList<MerchantStatementListResponse.Statement>();
        for (var day : calendar.calendar().days()) {
            if (day.from() == null || day.to() == null) continue;
            var line = repository.paidByMerchant(scope.platform().platformId(), day.from(), day.to()).stream()
                .filter(l -> l.merchantId() == id).findFirst();
            if (line.isEmpty()) continue;
            var l = line.get();
            statements.add(new MerchantStatementListResponse.Statement(day.date(),
                day.to().toInstant(ZoneOffset.UTC).toString(), l.count(), l.base().toPlainString(),
                l.discount().toPlainString(), l.pgFee().toPlainString(), l.platformFee().toPlainString(),
                l.seller().toPlainString(), BusinessCalendarService.koreanDate(l.serviceFrom()),
                BusinessCalendarService.koreanDate(l.serviceTo())));
        }
        statements.sort(Comparator.comparing(MerchantStatementListResponse.Statement::date).reversed());
        return new MerchantStatementListResponse(scope.merchant().name(), scope.platform().name(), statements,
            calendar.now());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 명세서 한 장(업무일)에 들어간 이 입점사의 주문별 정산 금액을 페이지로 돌려줍니다. 지급 구간이 없는 날짜는 빈 목록입니다.
     */
    public PlatformStatementItemsResponse items(Long merchantId, LocalDate date, int page, int size) {
        var scope = scope(merchantId);
        checkPage(page, size);
        var day = calendar.calendar().day(date).filter(d -> d.from() != null && d.to() != null);
        if (day.isEmpty()) return new PlatformStatementItemsResponse(date, List.of(), page, size, 0);
        long platformId = scope.platform().platformId();
        Long id = scope.merchant().merchantId();
        LocalDateTime from = day.get().from();
        LocalDateTime to = day.get().to();
        var items = repository.paidItems(platformId, id, from, to, page, size).stream()
            .map(i -> new PlatformStatementItemsResponse.Item(i.itemId(), i.orderId(), i.merchantName(),
                BusinessCalendarService.koreanDate(i.usedAt()), i.base().toPlainString(),
                i.platformFee().toPlainString(), i.seller().toPlainString(),
                i.paidAt() == null ? null : i.paidAt().toInstant(ZoneOffset.UTC).toString()))
            .toList();
        return new PlatformStatementItemsResponse(date, items, page, size,
            repository.paidItemCount(platformId, id, from, to));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 이 입점사의 등록 지급 계좌(은행·예금주·확인 상태, 번호 제외)와 승인 계약 조건, 받은 금액·다음 지급을 모읍니다.
     */
    public MerchantAccountResponse account(Long merchantId) {
        var scope = scope(merchantId);
        long id = scope.merchant().merchantId();
        var info = repository.merchants(scope.platform().platformId()).stream()
            .filter(m -> m.merchantId() == id).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var summary = participant.merchant(id).summary();
        return new MerchantAccountResponse(info.name(), info.code(), scope.platform().name(), info.status(),
            info.bankName(), info.accountHolder(), info.accountVerified(), info.accountStatus(),
            info.contractVersion(), PlatformViewService.feeRate(info.feeBps()),
            PlatformViewService.payoutRule(info.settlementCycle(), info.confirmRule()),
            summary.paidCount(), summary.paidAmount(), summary.lastPaidDate(),
            summary.dueCount(), summary.dueAmount(), summary.nextDate(), calendar.now());
    }

    /** 세션의 입점사 번호로만 범위를 정합니다. 없거나 모르는 번호면 403입니다. */
    private Scope scope(Long merchantId) {
        if (merchantId == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var merchant = dashboard.merchant(merchantId).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var platform = dashboard.platform(merchant.platformId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        return new Scope(merchant, platform);
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page는 0 이상, size는 1~50이어야 합니다.");
        }
    }

    private static MerchantSettlementListResponse.StatusCount count(String status,
                                                                    List<MerchantSettlementListResponse.Row> rows) {
        return new MerchantSettlementListResponse.StatusCount(status, rows.size(), rows.stream()
            .map(r -> new BigDecimal(Objects.requireNonNullElse(r.sellerAmount(), r.orderAmount())))
            .reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString());
    }
}
