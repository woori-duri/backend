/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 일정의 한국 날짜 경계·영업일·휴일·잘못된 정책과 저장 흐름을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.woori.wooriduri.settlement.repository.SettlementScheduleRepository;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class SettlementScheduleServiceTest {
    private String cycle(int days,String basis,String holidays) {
        return """
            {"payout_days":%d,"day_basis":"%s","payout_time":"10:00:00",
             "timezone":"Asia/Seoul","holiday_dates":%s}
            """.formatted(days,basis,holidays);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 달력일로 센 지급일이 일요일·휴일이면 다음 영업일(월요일)로 미뤄지는지 검증합니다.
     */
    @Test void calendarDaysStartFromKoreanDateAndMoveOffWeekend() {
        // UTC 금요일 16시는 한국 토요일 01시입니다. 1일 뒤는 일요일이라 월요일로 미룹니다.
        var result=SettlementScheduleService.calculate(LocalDateTime.of(2026,12,4,16,0),
            cycle(1,"CALENDAR_DAY","[\"2026-12-06\"]"));
        assertEquals(LocalDate.of(2026,12,7),result.date());
        assertEquals(LocalDateTime.of(2026,12,7,1,0),result.utcTime());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 달력일 지급일이 토요일이거나 월요일이 계약 휴일이면 다음 영업일로 미뤄지는지 검증합니다.
     */
    @Test void calendarDaysLandingOnSaturdayOrHolidayMoveToNextBusinessDay() {
        // 한국 12/3(목) + 2일 = 12/5(토) → 12/7(월)
        assertEquals(LocalDate.of(2026,12,7),SettlementScheduleService.calculate(
            LocalDateTime.of(2026,12,3,3,0),cycle(2,"CALENDAR_DAY","[]")).date());
        // 월요일이 계약 휴일이면 화요일
        assertEquals(LocalDate.of(2026,12,8),SettlementScheduleService.calculate(
            LocalDateTime.of(2026,12,3,3,0),cycle(2,"CALENDAR_DAY","[\"2026-12-07\"]")).date());
        // 평일이면 그대로
        assertEquals(LocalDate.of(2026,12,4),SettlementScheduleService.calculate(
            LocalDateTime.of(2026,12,3,3,0),cycle(1,"CALENDAR_DAY","[]")).date());
    }

    @Test void businessDaysSkipWeekendAndContractHolidays() {
        var result=SettlementScheduleService.calculate(LocalDateTime.of(2026,12,4,3,0),
            cycle(2,"BUSINESS_DAY","[\"2026-12-07\",\"2026-12-07\"]"));
        assertEquals(LocalDate.of(2026,12,9),result.date());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 0일 계약도 자격 날짜가 주말이면 다음 영업일로 미루고, 평일이면 지난 시각이어도 같은 날을 유지하는지 검증합니다.
     */
    @Test void zeroDaysMoveOffWeekendAndKeepWeekdayEvenForPastTime() {
        var weekend=SettlementScheduleService.calculate(LocalDateTime.of(2026,12,5,8,0),
            cycle(0,"BUSINESS_DAY","[\"2026-12-05\"]"));
        assertEquals(LocalDate.of(2026,12,7),weekend.date());
        assertEquals(LocalDateTime.of(2026,12,7,1,0),weekend.utcTime());
        var weekday=SettlementScheduleService.calculate(LocalDateTime.of(2026,12,4,8,0),
            cycle(0,"CALENDAR_DAY","[]"));
        assertEquals(LocalDate.of(2026,12,4),weekday.date());
        assertEquals(LocalDateTime.of(2026,12,4,1,0),weekday.utcTime());
    }

    @Test void handlesMonthYearAndLeapDayBoundaries() {
        assertEquals(LocalDate.of(2027,1,1),SettlementScheduleService.calculate(
            LocalDateTime.of(2026,12,31,1,0),cycle(1,"CALENDAR_DAY","[]")).date());
        assertEquals(LocalDate.of(2028,2,29),SettlementScheduleService.calculate(
            LocalDateTime.of(2028,2,28,1,0),cycle(1,"CALENDAR_DAY","[]")).date());
    }

    @Test void rejectsIncompleteOrUnsupportedPolicies() {
        var at=LocalDateTime.of(2026,12,3,1,0);
        for (String json : Arrays.asList(null,"{}","null","broken",cycle(-1,"CALENDAR_DAY","[]"),
                cycle(1,"UNKNOWN","[]"),cycle(1,"BUSINESS_DAY","[\"invalid\"]"),
                cycle(1,"CALENDAR_DAY","[]").replace("Asia/Seoul","UTC"),
                cycle(1,"CALENDAR_DAY","[]").replace("10:00:00","25:00:00"),
                cycle(1,"CALENDAR_DAY","[]").replace("\"payout_days\":1","\"payout_days\":1.5"))) {
            assertThrows(IllegalArgumentException.class,()->SettlementScheduleService.calculate(at,json));
        }
        assertThrows(IllegalArgumentException.class,()->SettlementScheduleService.calculate(null,cycle(1,"CALENDAR_DAY","[]")));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 정상 일정만 저장하고 정책 오류는 기록하며 동시 변경된 항목은 건너뛰는지 확인합니다.
     */
    @Test @SuppressWarnings("unchecked") void savesValidScheduleAndRecordsInvalidPolicy() {
        var repository=mock(SettlementScheduleRepository.class);
        var transaction=mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call->((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        var now=LocalDateTime.of(2026,12,3,1,0);
        var service=new SettlementScheduleService(repository,transaction,Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC));
        var valid=new SettlementScheduleRepository.Input(1,1L,now,cycle(1,"CALENDAR_DAY","[]"));
        var invalid=new SettlementScheduleRepository.Input(2,1L,now,"{}");
        when(repository.findAfter(0)).thenReturn(List.of(1L,2L,3L));
        when(repository.findAfter(3)).thenReturn(List.of());
        when(repository.findAllLocked(List.of(1L,2L,3L))).thenReturn(List.of(valid,invalid));
        assertEquals(1,service.schedulePending());
        verify(repository).saveAll(List.of(new SettlementScheduleRepository.Update(valid,LocalDate.of(2026,12,4),LocalDateTime.of(2026,12,4,1,0),now)));
        verify(repository).failAll(List.of(new SettlementScheduleRepository.Failure(2,"SETTLEMENT_CYCLE_INVALID",now)));
        verify(transaction,times(1)).execute(any());
    }
}
