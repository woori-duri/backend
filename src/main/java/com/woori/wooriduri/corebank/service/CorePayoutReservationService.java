/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 승인된 지급 지시를 잠금 안에서 다시 검사하고 필요한 돈을 한 번만 예약합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.corebank.repository.CoreDepositRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutReservationRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutReservationRepository.LockTargets;
import com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository.PayoutFacts;

@Service
public class CorePayoutReservationService {
    private final CorePayoutReservationRepository reservations;
    private final CorePayoutValidationRepository payouts;
    private final CoreDepositRepository accounts;
    private final CorePayoutValidationService validation;

    public CorePayoutReservationService(CorePayoutReservationRepository reservations,
                                        CorePayoutValidationRepository payouts,
                                        CoreDepositRepository accounts,
                                        CorePayoutValidationService validation) {
        this.reservations = reservations;
        this.payouts = payouts;
        this.accounts = accounts;
        this.validation = validation;
    }

    // 기존 예약의 재호출도 같은 지급 지시와 금액을 돌려준다.
    public record Reservation(long payoutId, long depositId, BigDecimal amount) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시 ID로 잠금·재검증·예약을 하나의 은행 DB 트랜잭션에서 처리합니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation reserve(long payoutId) {
        return reserveLocked(lockPayout(payoutId));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약과 이체가 같은 순서로 주문·입금·계좌·지급 지시를 잠급니다.
     */
    PayoutFacts lockPayout(long payoutId) {
        if (payoutId <= 0) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "지급 지시 ID는 양수여야 합니다.");
        }
        var targets = reservations.findLockTargets(payoutId).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "PAYOUT_NOT_FOUND", "지급 지시가 존재하지 않습니다."));

        // 공통 잠금 순서: 주문 → 입금 → 계좌 ID 오름차순 → 지급 지시 및 검증 근거.
        if (!reservations.lockOrder(targets.orderRecordId()) || !reservations.lockDeposit(targets.depositId())) {
            throw reservationConflict();
        }
        lockAccounts(targets);

        // 먼저 들어온 예약이 커밋된 뒤의 최신 상태를 읽는다.
        var facts = payouts.findLockedByPayoutId(payoutId).orElseThrow(this::reservationConflict);
        if (!targets.equals(new LockTargets(facts.orderRecordId(), facts.depositId(),
                                             facts.fromAccountId(), facts.toAccountId()))) {
            // 처음 읽은 연결이 바뀌었으면 이전 행의 잠금만으로는 안전하게 예약할 수 없다.
            throw reservationConflict();
        }
        return facts;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 이미 잠근 지급 지시에서 승인된 재원을 확보합니다.
     */
    Reservation reserveLocked(PayoutFacts facts) {
        long payoutId = facts.payoutId();
        if ("RESERVED".equals(facts.instructionStatus()) && facts.existingTransferStatus() == null) {
            // 재호출은 기존 예약을 확인하는 응답이다. 후속 이체는 실제 차감 전에 조건을 다시 검사한다.
            return new Reservation(payoutId, facts.depositId(), facts.instructionReserved());
        }

        return reserveApproved(validation.validate(facts, true));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 잠금 상태에서 검증을 마친 지급의 자금을 세 곳에 함께 예약합니다.
     */
    Reservation reserveApproved(CorePayoutValidationService.ValidatedPayout approved) {
        long payoutId = approved.payoutId();
        if (!reservations.markInstructionReserved(payoutId, approved.amount())
            || !reservations.addDepositReservation(approved.depositId(), approved.amount())
            || !reservations.addAccountHold(approved.fromAccountId(), approved.amount())) {
            // 셋 중 하나라도 실패하면 예외로 앞서 반영한 변경도 모두 되돌린다.
            throw reservationConflict();
        }
        return new Reservation(payoutId, approved.depositId(), approved.amount());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 처리와 같은 계좌 ID 순서로 출금·수취 계좌를 잠급니다.
     */
    private void lockAccounts(LockTargets targets) {
        long first = Math.min(targets.fromAccountId(), targets.toAccountId());
        long second = Math.max(targets.fromAccountId(), targets.toAccountId());
        if (accounts.lockAccount(first).isEmpty() || (first != second && accounts.lockAccount(second).isEmpty())) {
            throw reservationConflict();
        }
    }

    private CoreDepositException reservationConflict() {
        return new CoreDepositException(HttpStatus.CONFLICT, "PAYOUT_RESERVATION_CONFLICT", "지급 지시나 재원이 변경됐습니다. 상태를 다시 확인해주세요.");
    }
}
