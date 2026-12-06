/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 계약별 기준 시각과 경과 일수 및 거래 변경·보류 판정을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository.Facts;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionCallback;

class SettlementEligibilityServiceTest {
    private final LocalDateTime now=LocalDateTime.of(2026,12,3,3,0);
    private Facts facts(String source,String event,String days,String order,String completion,
            LocalDateTime completed,LocalDateTime approved,String trade,boolean revision,
            boolean active,boolean contract,boolean canceled,boolean held,String refund) {
        return new Facts(1,trade,revision,true,active,contract,source,event,days,order,completion,
            completed,approved,"APPROVED",canceled,held,refund);
    }
    private Facts normal(String source,String event,String days,LocalDateTime at) {
        return facts(source,event,days,"COMPLETED",event,at,at,"MATCHED",true,true,true,false,false,null);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 미이용 결제도 승인 시각에서 계약 일수가 지나면 대상이 되는지 확인합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 결제 승인 기준 계약도 이용 전이면 결제 후 며칠이 지나도 이용 대기이고, 이용 완료 시각부터 일수를 세는지 확인합니다(경계 포함).
     */
    @Test void paymentRuleWaitsForUsageAndCountsFromCompletion() {
        var unused=facts("PG","PAYMENT_APPROVED","2","PAID",null,null,now.minusDays(10),
            "MATCHED",true,true,true,false,false,null);
        var waiting=SettlementEligibilityService.decide(unused,now);
        assertEquals("WAITING_USAGE",waiting.status());
        assertEquals("SERVICE_NOT_COMPLETED",waiting.reason());
        assertNull(waiting.qualifiedAt());
        var used=facts("PG","PAYMENT_APPROVED","2","COMPLETED","FLIGHT_COMPLETED",now.minusDays(2),now.minusDays(10),
            "MATCHED",true,true,true,false,false,null);
        var result=SettlementEligibilityService.decide(used,now);
        assertEquals("ELIGIBLE",result.status());
        assertEquals(now,result.qualifiedAt());
        assertEquals("WAITING_USAGE",SettlementEligibilityService.decide(used,now.minusNanos(1)).status());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 서비스 완료 기준은 결제일 대신 완료 시각에 일수를 더하고 이벤트를 검증합니다.
     */
    @Test void platformUsesCompletionAndChecksEvent() {
        var f=facts("PLATFORM","DELIVERY_COMPLETED","1","COMPLETED","DELIVERY_COMPLETED",
            now.minusHours(12),now.minusDays(10),"MATCHED",true,true,true,false,false,null);
        assertEquals("WAITING_USAGE",SettlementEligibilityService.decide(f,now).status());
        assertEquals(now.plusHours(12),SettlementEligibilityService.decide(f,now.plusDays(1)).qualifiedAt());
        var missing=facts("PLATFORM","FLIGHT_COMPLETED","0","PAID",null,null,now.minusDays(1),
            "MATCHED",true,true,true,false,false,null);
        assertEquals("WAITING_USAGE",SettlementEligibilityService.decide(missing,now).status());
        var wrong=facts("PLATFORM","FLIGHT_COMPLETED","0","COMPLETED","DELIVERY_COMPLETED",now,now,
            "MATCHED",true,true,true,false,false,null);
        assertEquals("COMPLETION_EVENT_MISMATCH",SettlementEligibilityService.decide(wrong,now).reason());
    }

    @Test void invalidPolicyIsHeld() {
        for (String days : Arrays.asList(null,"-1","1.5","null","99999999999999999999"))
            assertEquals("HELD",SettlementEligibilityService.decide(normal("PG","PAYMENT_APPROVED",days,now),now).status());
        assertEquals("HELD",SettlementEligibilityService.decide(normal("PG","UNKNOWN","0",now),now).status());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 이용 완료 기준으로 바뀐 규칙에 맞춰, 환불·변경 판정 사례의 주문을 이용 완료 상태로 바꿨습니다(판정 기대값은 그대로).
     */
    @Test void changedTradeWaitsAndRefundsBlock() {
        for (String refund : List.of("REQUESTED","HELD","APPROVED","COMPLETED","BANK_RETURNED","REJECTED")) {
            var f=facts("PG","PAYMENT_APPROVED","0","COMPLETED",null,now,now,"MATCHED",true,true,true,false,false,refund);
            String expected=switch(refund) {
                case "REJECTED" -> "ELIGIBLE";
                case "COMPLETED","BANK_RETURNED" -> "EXCLUDED";
                default -> "HELD";
            };
            assertEquals(expected,SettlementEligibilityService.decide(f,now).status());
        }
        var stale=facts("PG","PAYMENT_APPROVED","0","COMPLETED",null,now,now,"MATCHED",false,true,true,false,false,null);
        assertEquals("WAITING_TRADE",SettlementEligibilityService.decide(stale,now).status());
        var canceled=facts("PG","PAYMENT_APPROVED","0","CANCELED",null,null,now,"MATCHED",true,true,true,true,false,null);
        assertEquals("EXCLUDED",SettlementEligibilityService.decide(canceled,now).status());
        var inactive=facts("PG","PAYMENT_APPROVED","0","COMPLETED",null,now,now,"MATCHED",true,false,true,false,false,null);
        assertEquals("HELD",SettlementEligibilityService.decide(inactive,now).status());
        var invalid=facts("PG","PAYMENT_APPROVED","0","COMPLETED",null,now,now,"MATCHED",true,true,false,false,false,null);
        assertEquals("HELD",SettlementEligibilityService.decide(invalid,now).status());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 재조회에서 승인된 항목이 사라지면 저장하지 않고 다음 커서로 진행합니다.
     */
    @Test @SuppressWarnings("unchecked") void skipsChangedItemsAndSavesDeterministicTime() {
        var repository=mock(SettlementEligibilityRepository.class);
        var transaction=mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        var service=new SettlementEligibilityService(repository,transaction,
            Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC));
        var f=normal("PG","PAYMENT_APPROVED","1",now.minusDays(2));
        when(repository.findAfter(0)).thenReturn(List.of(1L,2L));
        when(repository.findAfter(2)).thenReturn(List.of());
        when(repository.findAllLocked(List.of(1L,2L))).thenReturn(List.of(f));
        assertEquals(1,service.evaluatePending());
        verify(repository).saveAll(List.of(new SettlementEligibilityRepository.Update(f,"ELIGIBLE",null,now.minusDays(1),now)));
        verify(transaction,times(1)).execute(any());
        verify(repository).findAfter(2);
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미래 시연 날짜로 자격을 판정해도 검사 기록은 실제 실행 시각으로 저장하는지 검증합니다.
     */
    @Test @SuppressWarnings("unchecked") void selectedDateChangesEligibilityButNotRecordedTime() {
        var repository=mock(SettlementEligibilityRepository.class);
        var transaction=mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        var service=new SettlementEligibilityService(repository,transaction,
            Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC));
        var f=normal("PG","PAYMENT_APPROVED","2",now);
        when(repository.findAfter(0)).thenReturn(List.of(1L));
        when(repository.findAllLocked(List.of(1L))).thenReturn(List.of(f));
        assertEquals("WAITING_USAGE",SettlementEligibilityService.decide(f,now).status());
        assertEquals(1,service.evaluatePending(LocalDateTime.parse("2026-12-05T14:59:59.999")));
        verify(repository).saveAll(List.of(new SettlementEligibilityRepository.Update(f,"ELIGIBLE",null,now.plusDays(2),now)));
    }

}
