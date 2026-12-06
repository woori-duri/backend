/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험에서 은행 승인 템플릿 규칙(수수료율·정산 시작 조건·지급 주기·주말 순연)을 업종 예시 거래나 올린 거래 파일에 적용해 날짜별 지급·수수료 입금·은행 보관 잔액과 합계를 계산합니다. DB에는 아무것도 쓰지 않습니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.dto.TrialRuleResponse;
import com.woori.wooriduri.regist.dto.TrialSimulationRequest;
import com.woori.wooriduri.regist.dto.TrialSimulationResponse;
import com.woori.wooriduri.regist.repository.TrialRepository;
import com.woori.wooriduri.settlement.service.SettlementScheduleService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class TrialSimulationService {
    static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    /** 업종 예시 데이터의 체험 시작일. 목데이터 거래가 가장 많은 달의 첫날입니다. */
    static final LocalDate SAMPLE_START = LocalDate.of(2026, 12, 1);
    static final int MAX_TRADES = 5000;
    static final int MAX_SPAN_DAYS = 92;
    static final long MAX_AMOUNT = 1_000_000_000L;
    private static final int CHART_EXTRA_DAYS = 14;
    private static final Map<String, String> EVENT_LABELS = Map.of(
        "FLIGHT_COMPLETED", "탑승 완료", "DELIVERY_COMPLETED", "배송 완료", "PAYMENT_APPROVED", "결제 승인");
    private static final Map<String, Integer> ROW_QUOTA = Map.of("PAID", 4, "SHIFTED", 3, "BEFORE_USAGE", 2, "REFUNDED", 2);
    private static final List<DateTimeFormatter> TIME_FORMATS = List.of(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"), DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));

    private final TrialRepository repository;
    private final ObjectMapper json = new ObjectMapper();

    public TrialSimulationService(TrialRepository repository) {
        this.repository = repository;
    }

    /** 체험 거래 한 건. 시각은 한국 시간. */
    record Trade(String orderId, long amount, LocalDateTime paidAt, LocalDateTime completedAt, boolean canceled) {}

    /** 규칙 계산에 필요한 값. */
    record Rule(TrialRuleResponse.Rule view, String cycleJson, Set<LocalDate> holidays) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 항공·의약품의 은행 승인 템플릿을 업종별로 묶어 체험에서 고를 수 있는 규칙 목록으로 돌려줍니다.
     */
    public TrialRuleResponse rules() {
        var byIndustry = new LinkedHashMap<String, List<TrialRuleResponse.Rule>>();
        var names = new LinkedHashMap<String, String>();
        for (var t : repository.approvedTemplates()) {
            names.put(t.industryCode(), t.industryName());
            byIndustry.computeIfAbsent(t.industryCode(), k -> new ArrayList<>()).add(parse(t).view());
        }
        return new TrialRuleResponse(byIndustry.entrySet().stream()
            .map(e -> new TrialRuleResponse.Industry(e.getKey(), names.get(e.getKey()), e.getValue())).toList());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 고른 승인 규칙으로 체험 거래를 계산합니다. 취소는 환불, 이용 완료가 없으면 이용 전, 완료 건은 실제 정산과 같은 지급일 계산(주말·휴일 순연 포함)과 수수료 절사를 적용합니다.
     * 은행 보관 잔액은 결제일에 들어오고 지급일에 나가며, 취소 건은 결제일 당일 환불된 것으로 봅니다.
     */
    public TrialSimulationResponse simulate(TrialSimulationRequest request) {
        if (request == null || request.templateId() == null) throw bad("정산 규칙을 골라 주세요.");
        var template = repository.approvedTemplate(request.templateId())
            .orElseThrow(() -> bad("은행이 승인한 항공·의약품 규칙만 고를 수 있습니다."));
        Rule rule = parse(template);
        List<Trade> trades;
        LocalDate start;
        LocalDate end;
        int weeks;
        if ("SAMPLE".equals(request.source())) {
            weeks = request.weeks() == null ? 2 : request.weeks();
            if (weeks < 1 || weeks > 4) throw bad("체험 기간은 1~4주로 골라 주세요.");
            start = SAMPLE_START;
            end = start.plusDays(weeks * 7L - 1);
            trades = sample(template.industryCode(), start, end.plusDays(1));
        } else if ("UPLOAD".equals(request.source())) {
            trades = parseUpload(request.trades());
            start = trades.stream().map(t -> t.paidAt().toLocalDate()).min(Comparator.naturalOrder()).orElseThrow();
            end = trades.stream().map(t -> t.paidAt().toLocalDate()).max(Comparator.naturalOrder()).orElseThrow();
            if (ChronoUnit.DAYS.between(start, end) >= MAX_SPAN_DAYS) throw bad("결제일 범위는 92일 이내로 올려 주세요.");
            weeks = (int) Math.ceil((ChronoUnit.DAYS.between(start, end) + 1) / 7.0);
        } else {
            throw bad("거래 데이터를 골라 주세요.");
        }
        return compute(request.source(), rule, template.industryName(), start, end, weeks, trades);
    }

    TrialSimulationResponse compute(String source, Rule rule, String industryName, LocalDate start, LocalDate end,
                                    int weeks, List<Trade> trades) {
        record Result(Trade trade, String status, LocalDate qualified, SettlementScheduleService.Schedule schedule,
                      long fee, long seller) {}
        var results = new ArrayList<Result>();
        long orderAmount = 0, refundCount = 0, refundAmount = 0, beforeCount = 0, beforeAmount = 0;
        for (var t : trades) {
            orderAmount += t.amount();
            if (t.canceled()) {
                refundCount++;
                refundAmount += t.amount();
                results.add(new Result(t, "REFUNDED", null, null, 0, 0));
                continue;
            }
            if (t.completedAt() == null) {
                beforeCount++;
                beforeAmount += t.amount();
                results.add(new Result(t, "BEFORE_USAGE", null, null, 0, 0));
                continue;
            }
            LocalDateTime qualified = t.completedAt().plusDays(rule.view().confirmDays());
            LocalDateTime qualifiedUtc = qualified.atZone(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            SettlementScheduleService.Schedule schedule;
            try {
                schedule = SettlementScheduleService.calculate(qualifiedUtc, rule.cycleJson());
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "정산 규칙의 지급 주기를 계산하지 못했습니다.");
            }
            long fee = t.amount() * rule.view().feeBps() / 10_000;
            boolean shifted = !schedule.date().equals(rawPayoutDate(qualified.toLocalDate(), rule));
            results.add(new Result(t, shifted ? "SHIFTED" : "PAID", qualified.toLocalDate(), schedule, fee, t.amount() - fee));
        }
        var payouts = results.stream().filter(r -> r.schedule() != null).toList();
        LocalDate lastPayout = payouts.stream().map(r -> r.schedule().date()).max(Comparator.naturalOrder()).orElse(end);
        LocalDate chartEnd = lastPayout.isAfter(end) ? min(lastPayout, end.plusDays(CHART_EXTRA_DAYS)) : end;
        var dayMap = new LinkedHashMap<LocalDate, long[]>();
        for (LocalDate d = start; !d.isAfter(chartEnd); d = d.plusDays(1)) dayMap.put(d, new long[6]);
        // slot: 0 지급 건수, 1 입점사 지급, 2 수수료, 3 순연 건수, 4 결제 유입, 5 환불 유출
        for (var t : trades) {
            long[] slot = dayMap.get(t.paidAt().toLocalDate());
            if (slot == null) continue;
            slot[4] += t.amount();
            if (t.canceled()) slot[5] += t.amount();
        }
        long sellerTotal = 0, feeTotal = 0, shiftedTotal = 0, later = 0, daySum = 0;
        for (var r : payouts) {
            sellerTotal += r.seller();
            feeTotal += r.fee();
            if ("SHIFTED".equals(r.status())) shiftedTotal++;
            daySum += ChronoUnit.DAYS.between(r.trade().paidAt().toLocalDate(), r.schedule().date());
            long[] slot = dayMap.get(r.schedule().date());
            if (slot == null) {
                later++;
                continue;
            }
            slot[0]++;
            slot[1] += r.seller();
            slot[2] += r.fee();
            if ("SHIFTED".equals(r.status())) slot[3]++;
        }
        String avgDays = payouts.isEmpty() ? null
            : BigDecimal.valueOf(daySum).divide(BigDecimal.valueOf(payouts.size()), 1, RoundingMode.HALF_UP).toPlainString();
        var days = new ArrayList<TrialSimulationResponse.Day>(dayMap.size());
        long held = 0, maxHeld = 0;
        LocalDate maxHeldDate = start;
        for (var e : dayMap.entrySet()) {
            long[] v = e.getValue();
            held += v[4] - v[5] - v[1] - v[2];
            if (held > maxHeld) {
                maxHeld = held;
                maxHeldDate = e.getKey();
            }
            days.add(new TrialSimulationResponse.Day(e.getKey().toString(), isWeekend(e.getKey(), rule.holidays()),
                v[0], v[1], v[2], v[3], v[4], v[5], held));
        }
        long feeDays = payouts.stream().map(r -> r.schedule().date()).distinct().count();

        // 거래 한 건 예시: 순연되지 않은 지급 건 중 금액이 가운데쯤인 건.
        TrialSimulationResponse.Example example = null;
        var normal = payouts.stream().filter(r -> "PAID".equals(r.status())).sorted(Comparator.comparingLong(r -> r.trade().amount())).toList();
        var pool = normal.isEmpty() ? payouts.stream().sorted(Comparator.comparingLong(r -> r.trade().amount())).toList() : normal;
        if (!pool.isEmpty()) {
            var r = pool.get(pool.size() / 2);
            example = new TrialSimulationResponse.Example(r.trade().orderId(), r.trade().amount(),
                r.trade().paidAt().toLocalDate().toString(), r.trade().completedAt().toLocalDate().toString(),
                r.qualified().toString(), r.schedule().date().toString(), rule.view().payoutTime(), r.seller(), r.fee(), 0,
                "SHIFTED".equals(r.status()));
        }
        // 상태별 예시 거래: 상태마다 정해진 건수만큼 결제 순으로 뽑습니다.
        var taken = new LinkedHashMap<String, Integer>();
        var rows = new ArrayList<TrialSimulationResponse.Row>();
        for (var r : results) {
            int n = taken.getOrDefault(r.status(), 0);
            if (n >= ROW_QUOTA.get(r.status())) continue;
            taken.put(r.status(), n + 1);
            rows.add(new TrialSimulationResponse.Row(r.trade().orderId(), r.trade().amount(),
                r.trade().paidAt().toLocalDate().toString(),
                r.trade().completedAt() == null ? null : r.trade().completedAt().toLocalDate().toString(),
                r.schedule() == null ? null : r.schedule().date().toString(), r.seller(), r.fee(), r.status()));
        }
        rows.sort(Comparator.comparing(TrialSimulationResponse.Row::paidDate));
        var summary = new TrialSimulationResponse.Summary(trades.size(), orderAmount, refundCount, refundAmount,
            beforeCount, beforeAmount, payouts.size(), sellerTotal, feeTotal, shiftedTotal, avgDays, later, feeDays,
            maxHeld, maxHeld > 0 ? maxHeldDate.toString() : null);
        return new TrialSimulationResponse(source, rule.view(), industryName,
            new TrialSimulationResponse.Period(start.toString(), end.toString(), weeks), summary, days, example, rows);
    }

    /**
     * 주말·휴일이 없다고 쳤을 때의 지급일(확정일 + N 달력일). 실제 지급일이 이보다 늦으면 주말·휴일 때문에 늦어진 건으로 표시합니다.
     * 영업일 규칙은 주말을 세지 않아 순연이 생기지 않지만, 체험에서는 주말이 끼어 늦어진 것을 보여 주려고 달력일과 비교합니다.
     */
    static LocalDate rawPayoutDate(LocalDate qualified, Rule rule) {
        return qualified.plusDays(rule.view().payoutDays());
    }

    private List<Trade> sample(String industryCode, LocalDate from, LocalDate toExclusive) {
        var rows = repository.sampleTrades(industryCode, utc(from), utc(toExclusive), MAX_TRADES);
        String prefix = "AIR".equals(industryCode) ? "A-" : "P-";
        var trades = new ArrayList<Trade>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            var s = rows.get(i);
            trades.add(new Trade(prefix + (1001 + i), s.amount().longValueExact(), korea(s.paidAtUtc()),
                s.completedAtUtc() == null ? null : korea(s.completedAtUtc()), s.canceled()));
        }
        return trades;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 올린 CSV 거래를 검사합니다. 1~5,000건, 금액 1원~10억 원, 결제일 필수, 이용 완료는 결제보다 늦어야 하며 틀린 줄 번호를 알려 줍니다.
     */
    List<Trade> parseUpload(List<TrialSimulationRequest.Trade> input) {
        if (input == null || input.isEmpty()) throw bad("올린 파일에 거래가 없습니다.");
        if (input.size() > MAX_TRADES) throw bad("거래는 한 번에 5,000건까지 올릴 수 있습니다.");
        var trades = new ArrayList<Trade>(input.size());
        for (int i = 0; i < input.size(); i++) {
            var t = input.get(i);
            int line = i + 1;
            if (t == null) throw bad(line + "번째 거래가 비어 있습니다.");
            if (t.amount() == null || t.amount() < 1 || t.amount() > MAX_AMOUNT)
                throw bad(line + "번째 거래의 금액은 1원~10억 원이어야 합니다.");
            LocalDateTime paid = time(t.paidAt(), line, "결제일");
            if (paid == null) throw bad(line + "번째 거래의 결제일이 없습니다.");
            LocalDateTime completed = time(t.completedAt(), line, "이용 완료일");
            if (completed != null && completed.isBefore(paid)) throw bad(line + "번째 거래의 이용 완료일이 결제일보다 빠릅니다.");
            String id = t.orderId() == null ? "" : t.orderId().strip();
            if (id.isEmpty() || id.length() > 40) id = "U-" + (1000 + line);
            trades.add(new Trade(id, t.amount(), paid, completed, Boolean.TRUE.equals(t.canceled())));
        }
        trades.sort(Comparator.comparing(Trade::paidAt));
        return trades;
    }

    private static LocalDateTime time(String text, int line, String label) {
        if (text == null || text.isBlank()) return null;
        String value = text.strip();
        try {
            if (value.length() == 10) return LocalDate.parse(value).atTime(LocalTime.NOON);
            for (var f : TIME_FORMATS) {
                try {
                    return LocalDateTime.parse(value, f);
                } catch (DateTimeParseException ignored) {
                    // 다음 형식을 시도합니다.
                }
            }
        } catch (DateTimeParseException ignored) {
            // 아래에서 줄 번호와 함께 알립니다.
        }
        throw bad(line + "번째 거래의 " + label + " 형식을 확인해 주세요 (예: 2026-12-01 또는 2026-12-01 14:30).");
    }

    Rule parse(TrialRepository.Template t) {
        try {
            JsonNode fee = json.readTree(t.feePolicy());
            JsonNode confirm = json.readTree(t.confirmRule());
            JsonNode cycle = json.readTree(t.settlementCycle());
            BigDecimal rate = new BigDecimal(fee.path("rate").asText());
            int bps = rate.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).intValueExact();
            String event = confirm.path("event").asText();
            var holidays = new HashSet<LocalDate>();
            for (var h : cycle.path("holiday_dates")) holidays.add(LocalDate.parse(h.asText()));
            String time = cycle.path("payout_time").asText();
            var view = new TrialRuleResponse.Rule(t.templateId(), t.version(), rate.setScale(1, RoundingMode.HALF_UP).toPlainString(),
                bps, event, EVENT_LABELS.getOrDefault(event, event), confirm.path("days").asInt(0),
                cycle.path("payout_days").asInt(), cycle.path("day_basis").asText(), time.length() >= 5 ? time.substring(0, 5) : time);
            return new Rule(view, t.settlementCycle(), holidays);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "정산 규칙을 읽지 못했습니다.");
        }
    }

    private static boolean isWeekend(LocalDate date, Set<LocalDate> holidays) {
        return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY || holidays.contains(date);
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static LocalDateTime utc(LocalDate koreaDate) {
        return koreaDate.atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static LocalDateTime korea(LocalDateTime utc) {
        return utc.atZone(ZoneOffset.UTC).withZoneSameInstant(KOREA).toLocalDateTime();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
