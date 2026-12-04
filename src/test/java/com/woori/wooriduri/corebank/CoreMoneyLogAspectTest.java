/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 계정계 이체의 성공·실패가 로그에 남고 원래 결과와 예외가 유지되는지 확인합니다.
 */
package com.woori.wooriduri.corebank;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreMoneyLogAspect;
import com.woori.wooriduri.corebank.service.CoreTransferService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(OutputCaptureExtension.class)
class CoreMoneyLogAspectTest {
    @Test
    void logsResultAndReason(CapturedOutput output) {
        var target = mock(CoreTransferService.class);
        var done = new CoreTransferResponse("7", "1", "ACCOUNT-FROM", "ACCOUNT-TO", "5000", "h", "SUCCEEDED", 1, null, null, null);
        var blocked = new CoreDepositException(HttpStatus.CONFLICT, "BLOCKED_CODE", "막힘");
        when(target.execute("a", "k", "7")).thenReturn(done);
        when(target.execute("a", "k", "8")).thenThrow(blocked);
        when(target.execute("a", "k", "9\nFAKE")).thenThrow(blocked);
        var factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(new CoreMoneyLogAspect());
        CoreTransferService service = factory.getProxy();

        assertSame(done, service.execute("a", "k", "7"));
        assertSame(blocked, assertThrows(CoreDepositException.class, () -> service.execute("a", "k", "8")));
        assertThrows(CoreDepositException.class, () -> service.execute("a", "k", "9\nFAKE"));

        assertTrue(output.getAll().contains("계정계 이체 완료: 지급 지시 7, 금액 5000"));
        assertTrue(output.getAll().contains("계정계 이체 처리 안 됨: 대상 8, 사유 BLOCKED_CODE"));
        assertFalse(output.getAll().contains("ACCOUNT-"));
        assertFalse(output.getAll().contains("FAKE"));
    }
}
