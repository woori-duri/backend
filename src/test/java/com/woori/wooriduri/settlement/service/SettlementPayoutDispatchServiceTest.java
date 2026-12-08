/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 지급 조건 재검증·양측 지시 생성·중단 후 재전달·계정계 차단 및 명시적 재시도를 검증합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 지급 지시 이체를 같은 계좌 묶음 송금으로 바꾼 것에 맞춰 묶음 전달과 묶음 실패 시 한 건씩 다시 보내는 동작을 검증하도록 고쳤습니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferRetryRequest;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreTransferService;
import com.woori.wooriduri.settlement.repository.SettlementPayoutCheckRepository;
import com.woori.wooriduri.settlement.repository.SettlementPayoutInstructionRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class SettlementPayoutDispatchServiceTest {
    private final LocalDateTime asOf=LocalDateTime.parse("2026-12-05T14:59:59.999");
    private final SettlementPayoutInstructionRepository instructions=mock(SettlementPayoutInstructionRepository.class);
    private final SettlementPayoutCheckRepository checks=mock(SettlementPayoutCheckRepository.class);
    private final CoreTransferService transfers=mock(CoreTransferService.class);
    private final TransactionTemplate tx=mock(TransactionTemplate.class);
    private final SettlementPayoutDispatchService service;

    @SuppressWarnings("unchecked")
    SettlementPayoutDispatchServiceTest() {
        when(tx.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(null));
        service=new SettlementPayoutDispatchService(instructions,checks,transfers,tx,new ObjectMapper());
    }

    private SettlementPayoutCheckRepository.Facts facts(boolean due,boolean platformFee) {
        var base=new BigDecimal("10000");
        return new SettlementPayoutCheckRepository.Facts(1,1,1,LocalDate.of(2026,12,3),
            new BigDecimal(platformFee?"9700":"10000"),new BigDecimal(platformFee?"300":"0"),base,
            1L,1L,true,due,true,false,false,true,true,true,true,true,false,false,base,base,base);
    }
    private void prepare(boolean due,boolean platformFee) {
        var targets=new SettlementPayoutInstructionRepository.Targets(1,1L,1L,2L,3L);
        when(instructions.findPayableAfter(0)).thenReturn(List.of(1L));
        when(instructions.findTargets(1)).thenReturn(Optional.of(targets));
        when(instructions.lockTargets(targets)).thenReturn(true);
        when(checks.findAllLocked(eq(List.of(1L)),any(LocalDateTime.class))).thenReturn(List.of(facts(due,platformFee)));
        when(instructions.insertInstructions(eq(1L),any(LocalDateTime.class))).thenReturn(platformFee?2:1);
    }
    private CoreTransferService.BatchResult batch(int count) {
        return new CoreTransferService.BatchResult(1L,count,new java.math.BigDecimal("10000"));
    }
    private CoreTransferResponse succeeded(long id) {
        return new CoreTransferResponse(Long.toString(id),"1","1","2","10000","synthetic","SUCCEEDED",1,null,null,null);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 판매자·플랫폼 지시를 먼저 생성하고 계정계에 지시별 고정 키로 전달하는지 검증합니다.
     */
    @Test void preparesBothRecipientsAndUsesStableInstructionKeys() {
        prepare(true,true);
        when(instructions.findPendingGroups()).thenReturn(List.of(List.of(10L),List.of(11L)));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(10L))).thenReturn(batch(1));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(11L))).thenReturn(batch(1));
        var result=service.dispatchPayable(asOf);
        assertEquals(1,result.preparedItems());assertEquals(2,result.createdInstructions());assertEquals(2,result.paidInstructions());
        var order=inOrder(instructions,transfers);
        verify(checks).findAllLocked(List.of(1L),asOf);
        order.verify(instructions).insertInstructions(1,asOf);
        order.verify(transfers).executeBatch("settlement-batch","settlement-payout-",List.of(10L));
        order.verify(transfers).executeBatch("settlement-batch","settlement-payout-",List.of(11L));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 같은 계좌 지급은 한 번에 보내고, 묶음 중 한 건이 막히면 한 건씩 다시 보내 막힌 건만 실패로 남는지 검증합니다.
     */
    @Test void sendsSameAccountInstructionsTogetherAndSplitsWhenOneIsBlocked() {
        when(instructions.findPendingGroups()).thenReturn(List.of(List.of(10L,11L,12L)));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(10L,11L,12L))).thenThrow(
            new CoreDepositException(HttpStatus.CONFLICT,"PAYOUT_NOT_DUE","지급일 전"));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(10L))).thenReturn(batch(1));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(11L))).thenThrow(
            new CoreDepositException(HttpStatus.CONFLICT,"PAYOUT_NOT_DUE","지급일 전"));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(12L))).thenReturn(batch(1));
        var result=service.dispatchPayable();
        assertEquals(2,result.paidInstructions());assertEquals(1,result.failedInstructions());
        assertEquals(1,result.reasons().get("PAYOUT_NOT_DUE"));
        reset(transfers);
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(10L,11L,12L))).thenReturn(batch(3));
        assertEquals(3,service.dispatchPayable().paidInstructions());
        verify(transfers,times(1)).executeBatch(anyString(),anyString(),anyList());
    }

    @Test void blocksStalePayableResultWhenDueTimeHasNotArrived() {
        prepare(false,true);
        var result=service.dispatchPayable();
        assertEquals(1,result.blockedItems());
        assertTrue(result.reasons().containsKey("PAYOUT_NOT_DUE"));
        verify(instructions,never()).insertInstructions(anyLong(),any(LocalDateTime.class));verifyNoInteractions(transfers);
    }

    @Test void resumesExistingInstructionsWithoutCreatingNewOnes() {
        when(instructions.findPendingGroups()).thenReturn(List.of(List.of(11L)));
        when(transfers.executeBatch("settlement-batch","settlement-payout-",List.of(11L))).thenReturn(batch(1));
        assertEquals(1,service.dispatchPayable().paidInstructions());
        verify(instructions,never()).insertInstructions(anyLong(),any(LocalDateTime.class));
    }

    @Test void reportsCoreBlockingAndDoesNotAutomaticallyRetryFailedTransfers() {
        when(instructions.findPendingGroups()).thenReturn(List.of(List.of(10L)));
        when(transfers.executeBatch(anyString(),anyString(),eq(List.of(10L)))).thenThrow(
            new CoreDepositException(HttpStatus.CONFLICT,"TRANSFER_EXISTS","확정 실패 확인 필요"));
        var result=service.dispatchPayable();
        assertEquals(1,result.failedInstructions());assertEquals(1,result.reasons().get("TRANSFER_EXISTS"));
        verify(transfers,never()).retry(anyString(),anyString(),anyString(),any());
    }

    @Test void acceptsOneInstructionWhenPlatformFeeIsZeroAndRejectsPartialCreation() {
        prepare(true,false);
        assertEquals(1,service.dispatchPayable().createdInstructions());
        reset(instructions,checks);
        prepare(true,true);
        when(instructions.insertInstructions(eq(1L),any(LocalDateTime.class))).thenReturn(1);
        assertThrows(IllegalStateException.class,service::dispatchPayable);
        verifyNoInteractions(transfers);
    }

    @Test void requiresExplicitRetryAndPreservesCoreFailedStatusCheck() {
        service.retryInstruction(10,"operator-retry-1","원인 확인 완료");
        verify(transfers).retry("settlement-batch","operator-retry-1","10",new CoreTransferRetryRequest("원인 확인 완료","FAILED"));
    }
}
