/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 로그인한 플랫폼 소속 입점사 목록(계좌 확인·계약 조건·정산 현황), 업무일별 정산 명세, 주문별 정산 진행 목록을 만들어 돌려줍니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.analytics.dto.ParticipantDashboardResponse;
import com.woori.wooriduri.analytics.dto.PlatformMerchantListResponse;
import com.woori.wooriduri.analytics.dto.PlatformStatementItemsResponse;
import com.woori.wooriduri.analytics.dto.PlatformStatementListResponse;
import com.woori.wooriduri.analytics.dto.PlatformTransactionListResponse;
import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.analytics.repository.PlatformViewRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PlatformViewService {
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final int MAX_PAGE_SIZE = 50;
    /** 거래·정산 화면의 상태 순서. OrderRow.status 값과 같습니다. */
    private static final List<String> STATUSES = List.of("PAID", "DUE", "PENDING", "WAITING_USAGE", "HELD");
    private static final Map<String, String> EVENTS = Map.of(
        "FLIGHT_COMPLETED", "탑승 완료",
        "DELIVERY_COMPLETED", "배송 완료",
        "SERVICE_COMPLETED", "서비스 이용 완료");

    private final PlatformViewRepository repository;
    private final DashboardRepository dashboard;
    private final ParticipantDashboardService participant;
    private final BusinessCalendarService calendar;

    public PlatformViewService(PlatformViewRepository repository, DashboardRepository dashboard,
                               ParticipantDashboardService participant, BusinessCalendarService calendar) {
        this.repository = repository;
        this.dashboard = dashboard;
        this.participant = participant;
        this.calendar = calendar;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 세션의 플랫폼 번호로 소속 입점사만 모아 계좌 확인 여부, 승인 계약(수수료율·지급 규칙), 지급 완료·대기·보류 건수를 붙입니다.
     */
    public PlatformMerchantListResponse merchants(Long platformId) {
        var platform = platform(platformId);
        Map<Long, ParticipantDashboardResponse.MerchantRow> stats = participant.platform(platformId).merchants().stream()
            .collect(Collectors.toMap(ParticipantDashboardResponse.MerchantRow::merchantId, Function.identity()));
        var rows = repository.merchants(platformId).stream().map(m -> {
            var s = stats.get(m.merchantId());
            return new PlatformMerchantListResponse.Row(m.merchantId(), m.code(), m.name(), m.status(),
                m.bankName(), m.accountVerified(), m.accountStatus(), m.contractVersion(), m.contractStatus(),
                feeRate(m.feeBps()), payoutRule(m.settlementCycle(), m.confirmRule()),
                s == null ? 0 : s.paidCount(), s == null ? "0" : s.paidAmount(),
                s == null ? 0 : s.dueCount(), s == null ? "0" : s.dueAmount(),
                s == null || s.nextDate() == null ? null : s.nextDate().toString(),
                s == null ? 0 : s.waitingUsage(), s == null ? 0 : s.held());
        }).toList();
        return new PlatformMerchantListResponse(platform.name(), rows, calendar.now());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 업무일마다 그날 ④ 지급 처리 구간에 송금이 끝난 소속 입점사 정산을 모아 명세(매출, PG 수수료, 플랫폼 수수료, 입점사 판매대금)를 만듭니다. 지급이 없던 날은 뺍니다.
     */
    public PlatformStatementListResponse statements(Long platformId) {
        var platform = platform(platformId);
        var statements = new ArrayList<PlatformStatementListResponse.Statement>();
        for (var day : calendar.calendar().days()) {
            if (day.from() == null || day.to() == null) continue;
            var lines = repository.paidByMerchant(platformId, day.from(), day.to());
            if (lines.isEmpty()) continue;
            statements.add(new PlatformStatementListResponse.Statement(day.date(),
                day.to().toInstant(ZoneOffset.UTC).toString(),
                lines.stream().mapToLong(PlatformViewRepository.PaidLine::count).sum(),
                sum(lines, PlatformViewRepository.PaidLine::base), sum(lines, PlatformViewRepository.PaidLine::discount),
                sum(lines, PlatformViewRepository.PaidLine::pgFee), sum(lines, PlatformViewRepository.PaidLine::platformFee),
                sum(lines, PlatformViewRepository.PaidLine::seller),
                sum(lines, PlatformViewRepository.PaidLine::platformPayout),
                koreanDate(lines.stream().map(PlatformViewRepository.PaidLine::serviceFrom).filter(Objects::nonNull)
                    .min(Comparator.naturalOrder()).orElse(null)),
                koreanDate(lines.stream().map(PlatformViewRepository.PaidLine::serviceTo).filter(Objects::nonNull)
                    .max(Comparator.naturalOrder()).orElse(null)),
                lines.stream().map(l -> new PlatformStatementListResponse.MerchantLine(l.merchantId(), l.merchantName(),
                    l.count(), l.base().toPlainString(), l.platformFee().toPlainString(), l.seller().toPlainString()))
                    .toList()));
        }
        statements.sort(Comparator.comparing(PlatformStatementListResponse.Statement::date).reversed());
        return new PlatformStatementListResponse(platform.name(), statements, calendar.now());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 명세서 한 장(업무일)에 들어간 소속 입점사 주문별 정산 금액을 페이지로 돌려줍니다. 지급 구간이 없는 날짜는 빈 목록입니다.
     */
    public PlatformStatementItemsResponse items(Long platformId, LocalDate date, int page, int size) {
        platform(platformId);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page는 0 이상, size는 1~50이어야 합니다.");
        }
        var day = calendar.calendar().day(date).filter(d -> d.from() != null && d.to() != null);
        if (day.isEmpty()) return new PlatformStatementItemsResponse(date, List.of(), page, size, 0);
        LocalDateTime from = day.get().from();
        LocalDateTime to = day.get().to();
        var items = repository.paidItems(platformId, null, from, to, page, size).stream()
            .map(i -> new PlatformStatementItemsResponse.Item(i.itemId(), i.orderId(), i.merchantName(),
                koreanDate(i.usedAt()), i.base().toPlainString(), i.platformFee().toPlainString(),
                i.seller().toPlainString(), i.paidAt() == null ? null : i.paidAt().toInstant(ZoneOffset.UTC).toString()))
            .toList();
        return new PlatformStatementItemsResponse(date, items, page, size, repository.paidItemCount(platformId, null, from, to));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 소속 주문(q가 있으면 주문번호·입점사 이름에 q가 들어간 것만)의 상태별 건수·금액·플랫폼 수수료를 세고, 고른 상태(ALL이면 전체)의 주문별 정산 진행을 최근 주문 순으로 한 페이지 돌려줍니다.
     */
    public PlatformTransactionListResponse transactions(Long platformId, String status, int page, int size) {
        return transactions(platformId, status, null, page, size);
    }

    public PlatformTransactionListResponse transactions(Long platformId, String status, String q, int page, int size) {
        var platform = platform(platformId);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page는 0 이상, size는 1~50이어야 합니다.");
        }
        if (!"ALL".equals(status) && !STATUSES.contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status를 확인해 주세요.");
        }
        String keyword = q == null ? "" : q.strip().toLowerCase(java.util.Locale.ROOT);
        var rows = participant.platformOrders(platform.platformId()).stream()
            .filter(r -> keyword.isEmpty() || r.orderId().toLowerCase(java.util.Locale.ROOT).contains(keyword)
                || (r.merchantName() != null && r.merchantName().toLowerCase(java.util.Locale.ROOT).contains(keyword)))
            .toList();
        var counts = new ArrayList<PlatformTransactionListResponse.StatusCount>();
        counts.add(count("ALL", rows));
        for (String s : STATUSES) counts.add(count(s, rows.stream().filter(r -> s.equals(r.status())).toList()));
        var chosen = "ALL".equals(status) ? rows : rows.stream().filter(r -> status.equals(r.status())).toList();
        var items = chosen.stream().skip((long) page * size).limit(size).toList();
        return new PlatformTransactionListResponse(platform.name(), status, counts, items, page, size, chosen.size(),
            calendar.now());
    }

    private static PlatformTransactionListResponse.StatusCount count(String status,
                                                                     List<ParticipantDashboardResponse.OrderRow> rows) {
        return new PlatformTransactionListResponse.StatusCount(status, rows.size(), rows.stream()
            .map(r -> new BigDecimal(r.amount())).reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString(),
            rows.stream().map(ParticipantDashboardResponse.OrderRow::platformFee).filter(Objects::nonNull)
                .map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString());
    }

    private DashboardRepository.Platform platform(Long platformId) {
        if (platformId == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return dashboard.platform(platformId).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private static String sum(List<PlatformViewRepository.PaidLine> lines,
                              Function<PlatformViewRepository.PaidLine, BigDecimal> field) {
        return lines.stream().map(field).reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString();
    }

    private static LocalDate koreanDate(LocalDateTime utc) {
        return BusinessCalendarService.koreanDate(utc);
    }

    /** 700bps → "7%", 750 → "7.5%". */
    static String feeRate(Integer bps) {
        if (bps == null) return null;
        return BigDecimal.valueOf(bps, 2).stripTrailingZeros().toPlainString() + "%";
    }

    /** 계약의 확정 이벤트와 지급 주기로 "탑승 완료 후 영업일 3일 10:00 지급" 같은 문장을 만듭니다. */
    static String payoutRule(String settlementCycle, String confirmRule) {
        JsonNode cycle = read(settlementCycle);
        JsonNode confirm = read(confirmRule);
        if (cycle == null) return null;
        String event = confirm == null ? "서비스 이용 완료"
            : EVENTS.getOrDefault(confirm.path("event").asText(""), "서비스 이용 완료");
        String basis = "BUSINESS_DAY".equals(cycle.path("day_basis").asText("")) ? "영업일" : "달력일";
        int days = cycle.path("payout_days").asInt(0);
        String time = cycle.path("payout_time").asText("");
        String when = days == 0 ? "당일" : basis + " " + days + "일 뒤";
        return event + " 후 " + when + (time.length() >= 5 ? " " + time.substring(0, 5) : "") + " 지급";
    }

    private static JsonNode read(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JSON.readTree(json);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
