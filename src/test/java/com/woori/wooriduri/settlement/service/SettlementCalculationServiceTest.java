/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 수수료 반올림·금액 보존·계약 요율 범위와 재검증 실패 시 계산 차단을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.woori.wooriduri.settlement.repository.SettlementCalculationRepository;
import com.woori.wooriduri.settlement.repository.SettlementCalculationRepository.Input;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository;
import com.woori.wooriduri.settlement.repository.SettlementEligibilityRepository.Facts;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class SettlementCalculationServiceTest {
    private Input input(String amount,Integer bps) {
        return new Input(1,"V1",amount==null ? null : new BigDecimal(amount),bps);
    }

    @Test void roundsHalfUpAndPreservesPrincipal() {
        var amounts=SettlementCalculationService.calculate(input("1050",100));
        assertEquals(new BigDecimal("11"),amounts.fee());
        assertEquals(new BigDecimal("1039"),amounts.seller());
        for (int bps : new int[]{0,1,333,9999,10000}) {
            var result=SettlementCalculationService.calculate(input("9999999999999999999",bps));
            assertEquals(new BigDecimal("9999999999999999999"),result.fee().add(result.seller()));
            assertTrue(result.fee().signum()>=0);
            assertTrue(result.seller().signum()>=0);
        }
        assertEquals(BigDecimal.ZERO,SettlementCalculationService.calculate(input("100",10000)).seller());
        assertEquals(BigDecimal.ZERO,SettlementCalculationService.calculate(input("100",0)).fee());
    }

    @Test void blocksInvalidAmountsAndRates() {
        for (String amount : Arrays.asList(null,"0","-1","1.5","10000000000000000000"))
            assertThrows(IllegalArgumentException.class,()->SettlementCalculationService.calculate(input(amount,100)));
        for (Integer rate : Arrays.asList(null,-1,10001))
            assertThrows(IllegalArgumentException.class,()->SettlementCalculationService.calculate(input("1000",rate)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 취소 거래와 변경된 항목을 건너뛰고 정상 항목만 잠금 근거로 계산하는지 확인합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 정산이 이용 완료 후에만 되도록 바뀐 규칙에 맞춰, 정상 사례 주문을 이용 완료 상태(완료 시각 = 기존 기준 시각)로 바꿨습니다.
     */
    @Test @SuppressWarnings("unchecked") void revalidatesBeforeWritingAndSkipsProtectedItems() {
        var repository=mock(SettlementCalculationRepository.class);
        var eligibility=mock(SettlementEligibilityRepository.class);
        var transaction=mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call->((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        var now=LocalDateTime.of(2026,12,3,3,0);
        var service=new SettlementCalculationService(repository,eligibility,transaction,
            Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC));
        when(repository.findAfter(0)).thenReturn(List.of(1L,2L,3L));
        when(repository.findAfter(3)).thenReturn(List.of());
        var valid=new Facts(1,"MATCHED",true,true,true,true,"PG","PAYMENT_APPROVED","2",
            "COMPLETED",null,now.minusDays(1),now.minusDays(1),"APPROVED",false,false,null);
        var canceled=new Facts(2,"MATCHED",true,true,true,true,"PG","PAYMENT_APPROVED","0",
            "CANCELED",null,null,now.minusDays(1),"CANCELED",true,false,null);
        when(eligibility.findAllLocked(List.of(1L,2L,3L))).thenReturn(List.of(valid,canceled));
        var in=input("1050",100);
        when(repository.findAllLocked(List.of(1L))).thenReturn(List.of(new SettlementCalculationRepository.LockedInput(1,in)));
        assertEquals(1,service.calculatePending(now.plusDays(2)));
        verify(repository).saveAll(List.of(new SettlementCalculationRepository.Update(1,in,new BigDecimal("11"),new BigDecimal("1039"),now)));
        verify(repository).findAllLocked(List.of(1L));
        verify(eligibility).saveAll(List.of(
            new SettlementEligibilityRepository.Update(valid,"ELIGIBLE",null,now.plusDays(1),now),
            new SettlementEligibilityRepository.Update(canceled,"EXCLUDED","TRADE_CANCELED_OR_REFUNDED",null,now)));
        verify(transaction,times(1)).execute(any());
    }
}
