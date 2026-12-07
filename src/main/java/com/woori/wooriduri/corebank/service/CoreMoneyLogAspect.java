/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 계정계 입금·이체·묶음 송금·환불의 확정 결과와 실패 사유를 계좌번호 없이 로그로 남깁니다.
 */
package com.woori.wooriduri.corebank.service;

import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;
import com.woori.wooriduri.corebank.dto.CoreRefundResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 트랜잭션 바깥에서 실행되어 커밋이 끝난 뒤에만 완료로 기록한다. */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CoreMoneyLogAspect {
    private static final Logger log = LoggerFactory.getLogger(CoreMoneyLogAspect.class);

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 돈을 움직이는 메서드의 결과를 기록하고 원래 결과나 예외를 그대로 돌려줍니다.
     */
    @Around("""
        execution(public * com.woori.wooriduri.corebank.service.CoreDepositService.receive(..))
        || execution(public * com.woori.wooriduri.corebank.service.CoreTransferService.execute(..))
        || execution(public * com.woori.wooriduri.corebank.service.CoreTransferService.executeBatch(..))
        || execution(public * com.woori.wooriduri.corebank.service.CoreTransferService.retry(..))
        || execution(public * com.woori.wooriduri.corebank.service.CoreRefundService.execute(..))
        || execution(public * com.woori.wooriduri.corebank.service.CoreRefundService.retry(..))
        """)
    public Object record(ProceedingJoinPoint call) throws Throwable {
        String work = switch (call.getSignature().getDeclaringType().getSimpleName()) {
            case "CoreDepositService" -> "입금";
            case "CoreTransferService" -> "이체";
            default -> "환불";
        };
        try {
            Object result = call.proceed();
            switch (result) {
                case CoreDepositResponse r -> log.info("계정계 입금 완료: 입금 {}, 금액 {}", r.depositId(), r.amount());
                case CoreTransferResponse r -> log.info("계정계 이체 완료: 지급 지시 {}, 금액 {}", r.payoutId(), r.amount());
                case CoreTransferService.BatchResult r when r.batchId() != null ->
                    log.info("계정계 묶음 송금 완료: 묶음 {}, 지급 지시 {}건, 금액 {}", r.batchId(), r.paidCount(), r.amount());
                case CoreRefundResponse r -> log.info("계정계 환불 완료: 환불 {}, 금액 {}", r.refundId(), r.amount());
                case null, default -> { }
            }
            return result;
        } catch (CoreDepositException exception) {
            // 지급일을 기다리는 것은 오류가 아니다.
            log.atLevel("PAYOUT_NOT_DUE".equals(exception.code()) ? Level.INFO : Level.WARN)
                .log("계정계 {} 처리 안 됨: 대상 {}, 사유 {}", work, target(call.getArgs()[2]), exception.code());
            throw exception;
        } catch (Throwable exception) {
            log.error("계정계 {} 오류: 대상 {}", work, target(call.getArgs()[2]), exception);
            throw exception;
        }
    }

    /** 외부에서 받은 값이므로 줄바꿈 등으로 로그를 위조할 수 없는 형식만 남긴다. */
    private static String target(Object argument) {
        if (argument instanceof java.util.List<?> ids && !ids.isEmpty()) {
            // 묶음 송금은 첫 지급 지시 번호와 건수만 남긴다.
            return target(ids.getFirst()) + " 외 " + (ids.size() - 1) + "건";
        }
        String value = String.valueOf(argument instanceof CoreDepositCreateRequest r ? r.bankTransactionRef() : argument);
        return value.matches("[\\w:.-]{1,100}") ? value : "형식 오류";
    }
}
