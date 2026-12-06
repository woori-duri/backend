/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 로그인한 플랫폼 또는 입점사의 정산 항목만 모아 요약, 날짜별 흐름, 입점사별 현황, 다가오는 지급, 주문 목록과 전체 주문별 진행 상태(입점사는 정산 계산 내역 포함)를 만듭니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.analytics.dto.DashboardDay;
import com.woori.wooriduri.analytics.dto.MerchantSettlementListResponse;
import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse;
import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse.MerchantRow;
import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse.OrderRow;
import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse.Summary;
import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse.Upcoming;
import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.analytics.repository.DashboardRepository.Item;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ParticipantDashboardService {
    private static final int ORDER_ROWS = 8;
    private static final int UPCOMING_ROWS = 8;
    private static final Map<String, String> HOLD_REASONS = Map.of(
        "APPROVED_CONTRACT_NOT_FOUND", "승인된 계약을 찾지 못함",
        "PARTICIPANT_NOT_ACTIVE", "거래가 정지된 업체");

    private final BusinessCalendarService calendar;
    private final DashboardRepository repository;

    public ParticipantDashboardService(BusinessCalendarService calendar, DashboardRepository repository) {
        this.calendar = calendar;
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 세션의 플랫폼 번호로 그 플랫폼 소속 입점사 정산만 모읍니다. 다른 플랫폼 번호는 받지 않습니다.
     */
    public ParticipantDashboardResponse platform(Long platformId) {
        if (platformId == null) throw forbidden();
        var platform = repository.platform(platformId).orElseThrow(this::forbidden);
        return build(platform, null, repository.items(platformId, null));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 세션의 입점사 번호로 그 입점사 정산만 모읍니다.
     */
    public ParticipantDashboardResponse merchant(Long merchantId) {
        if (merchantId == null) throw forbidden();
        var merchant = repository.merchant(merchantId).orElseThrow(this::forbidden);
        var platform = repository.platform(merchant.platformId()).orElseThrow(this::forbidden);
        return build(platform, merchant, repository.items(platform.platformId(), merchantId));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 그 플랫폼 소속 정산 항목 전체를 최근 주문 순으로 주문별 진행 상태(지급 완료·지급일 대기·이용 전·보류·계산 중)와 함께 돌려줍니다.
     */
    public List<OrderRow> platformOrders(long platformId) {
        var cal = calendar.calendar();
        return repository.items(platformId, null).stream().map(i -> row(i, cal)).toList();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 한 입점사의 정산 항목 전체를 최근 주문 순으로 진행 상태와 계산 내역(기준액·할인·PG 수수료·플랫폼 수수료·판매대금)과 함께 돌려줍니다.
     */
    public List<MerchantSettlementListResponse.Row> merchantSettlements(long platformId, long merchantId) {
        var cal = calendar.calendar();
        return repository.items(platformId, merchantId).stream().map(i -> {
            boolean calculated = i.settlementAmount() != null;
            return new MerchantSettlementListResponse.Row(i.itemId(), i.orderId(),
                BusinessCalendarService.koreanDate(i.orderedAt()), BusinessCalendarService.koreanDate(i.serviceCompletedAt()),
                i.orderAmount().toPlainString(), calculated ? plain(i.settlementBase()) : null,
                calculated ? plain(i.discount()) : null, calculated ? plain(i.pgFee()) : null, platformFee(i),
                calculated ? i.settlementAmount().toPlainString() : null, i.scheduledPayoutDate(),
                paid(i) ? paidDay(i, cal) : null, status(i), held(i) ? holdReason(i) : null);
        }).toList();
    }

    private static String plain(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).toPlainString();
    }

    private ParticipantDashboardResponse build(DashboardRepository.Platform platform, DashboardRepository.Merchant merchant,
                                               List<Item> items) {
        var cal = calendar.calendar();
        LocalDate today = cal.businessDate() != null ? cal.businessDate()
            : cal.days().getLast().date();
        String merchantCode = merchant == null ? null : merchant.code();

        // 이달 주문(업무일이 속한 달 1일 ~ 업무일)
        LocalDate monthStart = today.withDayOfMonth(1);
        BigDecimal[] orderAmount = {BigDecimal.ZERO};
        long[] orders = repository.orders(platform.code(), merchantCode, BusinessCalendarService.startOf(monthStart),
            BusinessCalendarService.startOf(today.plusDays(1)), orderAmount);

        var paid = items.stream().filter(this::paid).toList();
        var due = items.stream().filter(this::due).toList();
        LocalDate nextDate = due.stream().map(Item::scheduledPayoutDate).min(Comparator.naturalOrder()).orElse(null);
        var next = due.stream().filter(i -> i.scheduledPayoutDate().equals(nextDate)).toList();
        LocalDate lastPaid = paid.stream().map(i -> paidDay(i, cal)).max(Comparator.naturalOrder()).orElse(null);
        var refund = repository.refunds(platform.code(), merchantCode);
        var summary = new Summary(orders[0], orderAmount[0].toPlainString(), orders[1],
            paid.size(), sum(paid, Item::paidAmount), lastPaid,
            due.size(), sum(due, Item::settlementAmount), nextDate, next.size(), sum(next, Item::settlementAmount),
            items.stream().filter(this::waitingUsage).count(), items.stream().filter(this::held).count(),
            items.size(), refund.count(), refund.amount().toPlainString());

        var days = new ArrayList<DashboardDay>();
        for (var day : cal.days()) {
            var paidThatDay = paid.stream().filter(i -> day.date().equals(paidDay(i, cal))).toList();
            var dueThatDay = "DONE".equals(day.state()) ? List.<Item>of()
                : due.stream().filter(i -> i.scheduledPayoutDate().equals(day.date())).toList();
            var pg = merchant == null ? repository.pgPayments(platform.code(), BusinessCalendarService.startOf(day.date()),
                BusinessCalendarService.startOf(day.date().plusDays(1))) : DashboardRepository.Amount.ZERO;
            // 아직 수집하지 않은 날의 PG 결제는 은행이 모르는 값이라 0으로 둔다.
            if (day.stepsDone() < 2 && !"DONE".equals(day.state())) pg = DashboardRepository.Amount.ZERO;
            days.add(new DashboardDay(day.date(), day.weekend(), day.stepsDone(), day.state(),
                paidThatDay.size(), sum(paidThatDay, Item::paidAmount), 0, "0",
                dueThatDay.size(), sum(dueThatDay, Item::settlementAmount), pg.count(), pg.amount().toPlainString()));
        }

        var merchants = new ArrayList<MerchantRow>();
        var list = merchant == null ? repository.merchantsOf(platform.platformId()) : List.of(merchant);
        for (var m : list) {
            Predicate<Item> mine = i -> i.merchantId() == m.merchantId();
            var mPaid = paid.stream().filter(mine).toList();
            var mDue = due.stream().filter(mine).toList();
            merchants.add(new MerchantRow(m.merchantId(), m.name(), m.status(), mPaid.size(), sum(mPaid, Item::paidAmount),
                mDue.size(), sum(mDue, Item::settlementAmount),
                mDue.stream().map(Item::scheduledPayoutDate).min(Comparator.naturalOrder()).orElse(null),
                items.stream().filter(mine).filter(this::waitingUsage).count(),
                items.stream().filter(mine).filter(this::held).count()));
        }

        // 다가오는 지급: 지급일·입점사별로 묶는다.
        var grouped = new TreeMap<String, List<Item>>();
        for (var i : due) grouped.computeIfAbsent(i.scheduledPayoutDate() + "|" + i.merchantName(), k -> new ArrayList<>()).add(i);
        var upcoming = grouped.values().stream().limit(UPCOMING_ROWS).map(g -> new Upcoming(
            g.getFirst().scheduledPayoutDate(), g.getFirst().merchantName(), g.size(), sum(g, Item::settlementAmount))).toList();

        var orderRows = items.stream().limit(ORDER_ROWS).map(i -> row(i, cal)).toList();
        var issues = items.stream().filter(this::held).limit(ORDER_ROWS).map(i -> row(i, cal)).toList();
        return new ParticipantDashboardResponse(merchant == null ? "PLATFORM" : "MERCHANT", platform.name(),
            merchant == null ? null : merchant.name(), cal.businessDate(), summary, days, merchants, upcoming,
            orderRows, issues, calendar.now());
    }

    private OrderRow row(Item i, BusinessCalendarService.Calendar cal) {
        String status = status(i);
        boolean orderAmount = i.settlementAmount() == null;
        return new OrderRow(i.itemId(), i.orderId(), i.merchantName(), BusinessCalendarService.koreanDate(i.orderedAt()),
            BusinessCalendarService.koreanDate(i.serviceCompletedAt()),
            (orderAmount ? i.orderAmount() : i.settlementAmount()).toPlainString(), orderAmount,
            i.scheduledPayoutDate(), paid(i) ? paidDay(i, cal) : null, status, held(i) ? holdReason(i) : null,
            platformFee(i));
    }

    private String status(Item i) {
        return paid(i) ? "PAID" : held(i) ? "HELD" : waitingUsage(i) ? "WAITING_USAGE" : due(i) ? "DUE" : "PENDING";
    }

    /** 지급 완료면 플랫폼 계좌로 실제 송금된 수수료, 아니면 계산된 수수료. 정산 계산 전이면 null. */
    private String platformFee(Item i) {
        if (paid(i) && i.platformPaidAmount() != null) return i.platformPaidAmount().toPlainString();
        if (i.settlementAmount() == null || i.platformFee() == null) return null;
        return i.platformFee().toPlainString();
    }

    /** 송금된 시각이 어느 업무일의 ④ 지급 구간에 들었는지로 지급일을 정한다. 구간 밖이면 한국 날짜. */
    private static LocalDate paidDay(Item i, BusinessCalendarService.Calendar cal) {
        for (var day : cal.days()) {
            if (day.from() != null && i.paidAt().isAfter(day.from()) && !i.paidAt().isAfter(day.to())) return day.date();
        }
        return BusinessCalendarService.koreanDate(i.paidAt());
    }

    private boolean paid(Item i) {
        return i.paidAt() != null;
    }

    private boolean held(Item i) {
        return !paid(i) && ("HELD".equals(i.eligibilityStatus()) || "HELD".equals(i.payoutStatus()));
    }

    private boolean waitingUsage(Item i) {
        return !paid(i) && "WAITING_USAGE".equals(i.eligibilityStatus());
    }

    private boolean due(Item i) {
        return !paid(i) && !held(i) && "APPROVED".equals(i.approvalStatus()) && i.scheduledPayoutDate() != null
            && !"EXCLUDED".equals(i.payoutStatus());
    }

    private static String holdReason(Item i) {
        if ("INVALID".equals(i.sellerCheckStatus())) return "입점사 정산 계좌 확인 필요";
        String reason = i.eligibilityReason() == null ? "" : i.eligibilityReason();
        return HOLD_REASONS.entrySet().stream().filter(e -> reason.startsWith(e.getKey())).map(Map.Entry::getValue)
            .findFirst().orElse("은행 확인 중");
    }

    private static String sum(List<Item> items, java.util.function.Function<Item, BigDecimal> amount) {
        return items.stream().map(amount).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add)
            .toPlainString();
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "조회할 수 있는 소속 정보가 없습니다.");
    }
}
