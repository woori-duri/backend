/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 승인 전 금액·계약·일정 재검증과 거래 취소·중복 승인 방지를 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.woori.wooriduri.settlement.repository.*;
import com.woori.wooriduri.settlement.repository.SettlementApprovalRepository.Input;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository.Facts;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class SettlementApprovalServiceTest {
    private final LocalDateTime now=LocalDateTime.of(2026,12,3,1,0);
    private Input input(boolean evidence,String seller,String cycle,LocalDateTime qualified,LocalDateTime scheduled) {
        return input(1,evidence,seller,cycle,qualified,scheduled);
    }
    private Input input(long id,boolean evidence,String seller,String cycle,LocalDateTime qualified,LocalDateTime scheduled) {
        return new Input(id,1,"V1",new BigDecimal("10000"),300,new BigDecimal("10000"),
            new BigDecimal("300"),seller==null ? null : new BigDecimal(seller),new BigDecimal("300"),
            BigDecimal.ZERO,BigDecimal.ZERO,qualified,LocalDate.of(2026,12,3),scheduled,cycle,evidence);
    }
    private String cycle() {
        return """
            {"payout_days":1,"day_basis":"CALENDAR_DAY","payout_time":"10:00:00",
             "timezone":"Asia/Seoul","holiday_dates":[]}
            """;
    }
    @Test void validatesCorrectCalculationAndFutureApprovalSchedule() {
        assertNull(SettlementApprovalService.validate(input(true,"9700",cycle(),now.minusDays(1),now),now.minusDays(1)));
    }
    @Test void blocksChangedEvidenceAmountsAndSchedule() {
        assertEquals("APPROVAL_EVIDENCE_CHANGED",SettlementApprovalService.validate(input(false,"9700",cycle(),now.minusDays(1),now),now.minusDays(1)));
        for (String amount : Arrays.asList("9701","-1",null))
            assertEquals("APPROVAL_AMOUNT_MISMATCH",SettlementApprovalService.validate(input(true,amount,cycle(),now.minusDays(1),now),now.minusDays(1)));
        assertEquals("APPROVAL_QUALIFIED_AT_CHANGED",SettlementApprovalService.validate(input(true,"9700",cycle(),now,now),now.minusDays(1)));
        assertEquals("APPROVAL_SCHEDULE_CHANGED",SettlementApprovalService.validate(input(true,"9700",cycle(),now.minusDays(1),now.plusHours(1)),now.minusDays(1)));
        assertEquals("APPROVAL_POLICY_INVALID",SettlementApprovalService.validate(input(true,"9700","{}",now.minusDays(1),now),now.minusDays(1)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 정상 거래만 승인하고 취소 거래는 보류하며 동시 승인된 항목은 건너뜁니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 정산이 이용 완료 후에만 되도록 바뀐 규칙에 맞춰, 정상 사례 주문을 이용 완료 상태(완료 시각 = 기존 기준 시각)로 바꿨습니다.
     */
    @Test @SuppressWarnings("unchecked") void approvesOnlyRevalidatedItems() {
        var repository=mock(SettlementApprovalRepository.class);
        var eligibility=mock(SettlementEligibilityRepository.class);
        var tx=mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(call->((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        var service=new SettlementApprovalService(repository,eligibility,tx,Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC));
        when(repository.findAfter(0)).thenReturn(List.of(1L,2L,3L));
        when(repository.findAfter(3)).thenReturn(List.of());
        var normal=new Facts(1,"MATCHED",true,true,true,true,"PG","PAYMENT_APPROVED","0",
            "COMPLETED",null,now.plusHours(1),now.plusHours(1),"APPROVED",false,false,null);
        var canceled=new Facts(2,"MATCHED",true,true,true,true,"PG","PAYMENT_APPROVED","0",
            "CANCELED",null,null,now.minusDays(1),"CANCELED",true,false,null);
        when(eligibility.findAllForApproval(List.of(1L,2L,3L))).thenReturn(List.of(normal,canceled));
        when(repository.findAllLocked(List.of(1L,2L))).thenReturn(List.of(
            input(true,"9700",cycle().replace("\"payout_days\":1","\"payout_days\":0"),now.plusHours(1),now),input(2,true,"9700",cycle(),now.minusDays(1),now)));
        when(repository.approveAll(List.of(new SettlementApprovalRepository.Approval(1,now)))).thenReturn(1);
        assertEquals(new SettlementApprovalService.Result(1,1),service.approvePending(now.plusDays(2)));
        verify(repository).holdAll(List.of(new SettlementApprovalRepository.Hold(2,"TRADE_CANCELED_OR_REFUNDED",now)));
        verify(repository).approveAll(List.of(new SettlementApprovalRepository.Approval(1,now)));
        verify(repository).findAllLocked(List.of(1L,2L));
        verify(eligibility,never()).saveAll(anyList());
        verify(tx,times(1)).execute(any());
    }
}
