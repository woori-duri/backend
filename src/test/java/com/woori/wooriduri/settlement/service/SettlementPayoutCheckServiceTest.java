/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 가능·시간 대기·재원 부족·계좌 보류·취소·중복과 검사 결과 저장을 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository;
import com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository.Facts;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class SettlementPayoutCheckServiceTest {
    private static BigDecimal money(String value) { return new BigDecimal(value); }
    private static class Fixture {
        boolean approved=true,due=true,clear=true,canceled=false,held=false,completed=true,recipient=true,
            source=true,matched=true,linked=true,mismatch=false,duplicate=false;
        Long deposit=1L;
        BigDecimal seller=money("9700"),platform=money("300"),allocated=money("10000"),
            depositAvailable=money("10000"),accountAvailable=money("10000");
        Facts facts() {
            return new Facts(1,1,1,LocalDate.of(2026,12,3),seller,platform,money("10000"),1L,deposit,
                approved,due,clear,canceled,held,completed,recipient,source,matched,linked,mismatch,duplicate,
                allocated,depositAvailable,accountAvailable);
        }
    }
    @Test void payableRequiresFundsForBothRecipients() {
        var f=new Fixture();
        assertEquals("PAYABLE",SettlementPayoutCheckService.decide(f.facts()).status());
        f.depositAvailable=money("9700");
        var result=SettlementPayoutCheckService.decide(f.facts());
        assertEquals("WAITING",result.status());
        assertEquals("INSUFFICIENT",result.fund());
        assertEquals(money("9700"),result.available());
        f.depositAvailable=money("20000"); f.accountAvailable=money("9999");
        assertEquals("WAITING",SettlementPayoutCheckService.decide(f.facts()).status());
        f.accountAvailable=money("20000"); f.allocated=money("9999");
        assertEquals("WAITING",SettlementPayoutCheckService.decide(f.facts()).status());
    }
    @Test void waitsForDueDateCompletedServiceAndDeposit() {
        var f=new Fixture();f.due=false;
        assertTrue(SettlementPayoutCheckService.decide(f.facts()).reasons().contains("PAYOUT_NOT_DUE"));
        assertEquals("WAITING",SettlementPayoutCheckService.decide(f.facts()).status());
        f.due=true;f.completed=false;
        assertEquals("WAITING",SettlementPayoutCheckService.decide(f.facts()).status());
        f.completed=true;f.deposit=null;f.matched=false;f.linked=false;f.source=false;
        assertEquals("WAITING",SettlementPayoutCheckService.decide(f.facts()).status());
    }
    @Test void holdsInvalidAccountsMismatchAndChangedTrade() {
        var f=new Fixture();f.recipient=false;
        assertEquals("HELD",SettlementPayoutCheckService.decide(f.facts()).status());
        f.recipient=true;f.source=false;
        assertEquals("HELD",SettlementPayoutCheckService.decide(f.facts()).status());
        f.source=true;f.mismatch=true;
        assertEquals("MISMATCHED",SettlementPayoutCheckService.decide(f.facts()).fund());
        assertEquals("HELD",SettlementPayoutCheckService.decide(f.facts()).status());
        f.mismatch=false;f.clear=false;
        assertEquals("HELD",SettlementPayoutCheckService.decide(f.facts()).status());
        f.clear=true;f.approved=false;
        assertEquals("HELD",SettlementPayoutCheckService.decide(f.facts()).status());
        f.approved=true;f.seller=money("9701");
        assertEquals("HELD",SettlementPayoutCheckService.decide(f.facts()).status());
    }
    @Test void excludesCanceledDuplicateAndZeroSellerAmounts() {
        var f=new Fixture();f.canceled=true;
        assertEquals("EXCLUDED",SettlementPayoutCheckService.decide(f.facts()).status());
        f.canceled=false;f.duplicate=true;
        assertEquals("EXCLUDED",SettlementPayoutCheckService.decide(f.facts()).status());
        f.duplicate=false;f.seller=BigDecimal.ZERO;f.platform=money("10000");
        assertEquals("EXCLUDED",SettlementPayoutCheckService.decide(f.facts()).status());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 조회 결과와 사유를 JSON으로 저장하고 상태별 검사 건수를 반환합니다.
     */
    @Test @SuppressWarnings("unchecked") void storesFactsAndReasonsAndSkipsMissingItems() {
        var repository=mock(SettlementPayoutCheckRepository.class);
        var tx=mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(call->((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        var now=LocalDateTime.of(2026,12,3,1,0);
        var service=new SettlementPayoutCheckService(repository,tx,Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC),new ObjectMapper());
        var facts=new Fixture().facts();
        when(repository.findAfter(0)).thenReturn(List.of(1L,2L));
        when(repository.findAfter(2)).thenReturn(List.of());
        var asOf=LocalDateTime.parse("2026-12-05T14:59:59.999");
        when(repository.findAllLocked(List.of(1L,2L),asOf)).thenReturn(List.of(facts));
        assertEquals(new SettlementPayoutCheckService.Result(1,0,0,0),service.checkPending(asOf));
        var captor=org.mockito.ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(captor.capture());
        var row=(SettlementPayoutCheckRepository.Update)captor.getValue().getFirst();
        assertEquals(facts,row.facts());
        assertEquals("PAYABLE",row.status());
        assertEquals("SUFFICIENT",row.fund());
        assertEquals(money("10000"),row.available());
        assertEquals("[]",row.reasons());
        assertTrue(row.snapshot().contains("depositAvailable"));
        assertEquals(now,row.now());
        verify(tx,times(1)).execute(any());
    }
}
