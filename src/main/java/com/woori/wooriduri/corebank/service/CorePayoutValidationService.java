/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 신규 지급과 확정 실패 재시도가 현재 지급 조건을 충족하는지 검사합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.corebank.repository.CoreDepositAllocationRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository.PayoutFacts;

@Service
public class CorePayoutValidationService {
    private final CorePayoutValidationRepository payouts;
    private final CoreDepositAllocationRepository allocations;

    public CorePayoutValidationService(CorePayoutValidationRepository payouts,
                                       CoreDepositAllocationRepository allocations) {
        this.payouts = payouts;
        this.allocations = allocations;
    }

    // 검사에 통과한 금액과 계좌는 모두 지급 지시에 저장된 값이다.
    public record ValidatedPayout(long payoutId, long depositId, long paymentRecordId,
                                  long fromAccountId, long toAccountId, BigDecimal amount) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시 ID만 받아 현재 재원과 지급 조건을 확인합니다.
     */
    // 은행 DB를 사용하는 기존 트랜잭션 관리자로 두 조회를 같은 시점에 읽는다.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ValidatedPayout validateNewPayout(long payoutId) {
        if (payoutId <= 0) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "지급 지시 ID는 양수여야 합니다.");
        }
        var facts = payouts.findByPayoutId(payoutId).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "PAYOUT_NOT_FOUND", "지급 지시가 존재하지 않습니다."));
        return validate(facts, false);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 대사·승인·지급일·계좌·결제 재원 조건을 순서대로 검사합니다.
     */
    ValidatedPayout validate(PayoutFacts facts, boolean lockPayment) {
        return validate(facts, lockPayment, false, null);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 이미 확보한 재원을 현재도 해당 지시에 사용할 수 있는지 확인합니다.
     */
    ValidatedPayout validateReserved(PayoutFacts facts) {
        return validate(facts, true, true, null);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 기존 이체가 FAILED일 때만 원래 지시의 재원과 최신 지급 조건을 검사합니다.
     */
    ValidatedPayout validateFailedRetry(PayoutFacts facts, boolean useReservation) {
        // 새 지급에서 실행 이력이 있는 건을 막는 규칙은 유지한다.
        return validate(facts, true, useReservation, "FAILED");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 신규 예약과 확보된 재원의 지급에 같은 승인·계좌·대사 규칙을 적용합니다.
     */
    private ValidatedPayout validate(PayoutFacts facts, boolean lockPayment, boolean useReservation,
                                     String expectedTransferStatus) {
        // 신규 지급에는 기존 이체가 없어야 하고 재시도에는 확정 실패 이체가 있어야 한다.
        if (!Objects.equals(facts.existingTransferStatus(), expectedTransferStatus)) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "TRANSFER_EXISTS", "기존 이체의 처리 상태를 확인해주세요.");
        }
        if (!facts.depositMatched()) {
            throw blocked("DEPOSIT_NOT_MATCHED", "입금과 PG 명세의 대사가 완료되지 않았습니다.");
        }
        String requiredStatus = useReservation ? "RESERVED" : "SCHEDULED";
        if (!requiredStatus.equals(facts.instructionStatus()) || !facts.approved()) {
            throw blocked("PAYOUT_NOT_APPROVED", "실행 가능한 승인 지급 지시가 아닙니다.");
        }
        if (!facts.due()) {
            throw blocked("PAYOUT_NOT_DUE", "지급 예정 시각이 아직 되지 않았습니다.");
        }
        if (!facts.paymentLinked() || facts.paymentRecordId() == null) {
            throw blocked("PAYMENT_NOT_ALLOCATED", "해당 입금에 대사 완료된 결제 재원이 연결되지 않았습니다.");
        }
        if (!facts.orderAndPaymentClear()) {
            throw blocked("PAYMENT_BLOCKED", "주문 또는 결제의 보류·취소·반환·수수료 상태를 확인해주세요.");
        }
        if (!facts.recipientValid()) {
            throw blocked("ACCOUNT_NOT_PAYABLE", "출금 계좌나 검증된 수취 계좌를 사용할 수 없습니다.");
        }

        // 같은 결제의 배정액만 사용한다. 공용 계좌 잔액이 커도 다른 결제의 돈을 쓰면 안 된다.
        var paymentAllocation = lockPayment
            ? allocations.findLockedPayment(facts.depositId(), facts.paymentRecordId())
            : allocations.findPayment(facts.depositId(), facts.paymentRecordId());
        var payment = paymentAllocation.orElseThrow(() ->
            blocked("PAYMENT_NOT_ALLOCATED", "해당 입금에 결제 재원이 연결되지 않았습니다."));
        // 예약 건은 자기 금액이 이미 남은 돈에서 빠져 있다. 기존 예약이 그대로인지 확인한다.
        if (useReservation) {
            if (facts.instructionReserved().compareTo(facts.amount()) != 0
                || new BigDecimal(payment.reservedAmount()).compareTo(facts.amount()) < 0
                || facts.depositReserved().compareTo(facts.amount()) < 0
                || facts.accountHeld().compareTo(facts.amount()) < 0) {
                throw blocked("RESERVATION_NOT_AVAILABLE", "지급 지시에 연결된 예약 금액을 확인할 수 없습니다.");
            }
        } else if (facts.amount().compareTo(new BigDecimal(payment.availableAmount())) > 0
            || facts.amount().compareTo(facts.depositAvailable()) > 0
            || facts.amount().compareTo(facts.accountAvailable()) > 0) {
            throw blocked("INSUFFICIENT_FUNDS", "결제·합산 입금·출금 계좌 중 가용재원이 부족합니다.");
        }

        // 호출한 쪽이 잠금을 잡은 경우에는 같은 트랜잭션에서 이 결과를 예약에 사용한다.
        return new ValidatedPayout(facts.payoutId(), facts.depositId(), facts.paymentRecordId(),
            facts.fromAccountId(), facts.toAccountId(), facts.amount());
    }

    private CoreDepositException blocked(String code, String message) {
        return new CoreDepositException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }
}
