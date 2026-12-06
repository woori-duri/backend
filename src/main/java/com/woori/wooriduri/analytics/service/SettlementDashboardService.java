/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 담당 대시보드에 날짜별 처리 결과, 지급일 대기, 문제 유형 건수, 처리 지연·송금 확인 중 건수를 모아 돌려줍니다.
 */
package com.woori.wooriduri.analytics.service;

import com.woori.wooriduri.analytics.dto.DashboardDay;
import com.woori.wooriduri.analytics.dto.SettlementDashboardResponse;
import com.woori.wooriduri.analytics.repository.DashboardRepository;
import com.woori.wooriduri.settlement.service.SettlementIssueService;
import java.time.ZoneOffset;
import java.util.ArrayList;
import org.springframework.stereotype.Service;

@Service
public class SettlementDashboardService {
    private final BusinessCalendarService calendar;
    private final DashboardRepository repository;
    private final SettlementIssueService issues;

    public SettlementDashboardService(BusinessCalendarService calendar, DashboardRepository repository,
                                      SettlementIssueService issues) {
        this.calendar = calendar;
        this.repository = repository;
        this.issues = issues;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 업무일 8칸마다 그날 ④ 지급 구간에 끝난 지급·환불과, 아직 처리 전인 날의 지급일 대기 건을 붙여 돌려줍니다.
     *       처리 지연은 지급까지 끝난 마지막 업무일(주말이면 그 전 영업일)에 지급일이 됐는데 안 나간 건입니다.
     */
    public SettlementDashboardResponse dashboard() {
        var cal = calendar.calendar();
        var first = cal.days().getFirst().date();
        var last = cal.days().getLast().date();
        var due = repository.dueByDate(first, last, null, null);
        var days = new ArrayList<DashboardDay>();
        for (var day : cal.days()) {
            long paidCount = 0, refundCount = 0;
            String paidAmount = "0", refundAmount = "0";
            if (day.from() != null) {
                var done = issues.processed(day.from().toInstant(ZoneOffset.UTC).toString(),
                    day.to().toInstant(ZoneOffset.UTC).toString());
                paidCount = done.paidCount();
                paidAmount = done.paidAmount();
                refundCount = done.refundCount();
                refundAmount = done.refundAmount();
            }
            // 지급까지 끝난 날은 대기 건을 보여 주지 않는다(그날 못 나간 건은 처리 지연·보류로 따로 센다).
            var waiting = "DONE".equals(day.state()) ? DashboardRepository.Amount.ZERO
                : due.getOrDefault(day.date(), DashboardRepository.Amount.ZERO);
            days.add(new DashboardDay(day.date(), day.weekend(), day.stepsDone(), day.state(), paidCount, paidAmount,
                refundCount, refundAmount, waiting.count(), waiting.amount().toPlainString(), 0, "0"));
        }
        var counts = issues.summary().types().stream()
            .map(t -> new SettlementDashboardResponse.IssueCount(t.type(), t.label(), t.count())).toList();
        long delayed = cal.businessDate() == null ? 0
            : repository.delayed(BusinessCalendarService.lastBankDay(cal.businessDate()));
        return new SettlementDashboardResponse(cal.businessDate(), cal.nextDate(), cal.nextStep(), days, counts,
            delayed, repository.transferPending(), calendar.now());
    }
}
