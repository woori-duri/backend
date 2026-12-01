/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 승인된 전액 반환을 한 번만 처리하고 정산계의 결과 조회 범위를 검사합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.corebank.dto.CoreRefundResponse;
import com.woori.wooriduri.corebank.dto.CoreRefundRetryRequest;
import com.woori.wooriduri.corebank.dto.CoreRefundListResponse;
import com.woori.wooriduri.corebank.repository.CoreDepositRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutReservationRepository;
import com.woori.wooriduri.corebank.repository.CoreRefundRepository;
import com.woori.wooriduri.corebank.repository.CoreRefundRepository.Facts;

@Service
public class CoreRefundService {
    private static final Set<String> CANCELABLE_PAYOUTS = Set.of("SCHEDULED", "RESERVED", "HELD");
    private final CoreRefundRepository refunds;
    private final CorePayoutReservationRepository locks;
    private final CoreDepositRepository accounts;

    public CoreRefundService(CoreRefundRepository refunds, CorePayoutReservationRepository locks,
                             CoreDepositRepository accounts) {
        this.refunds = refunds;
        this.locks = locks;
        this.accounts = accounts;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 승인된 반환 지시를 확인해 PG 반환과 원장을 하나의 은행 DB 트랜잭션으로 확정합니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CoreRefundResponse execute(String actor, String key, String instructionId) {
        return process(actor, key, instructionId, null);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 실패가 확정된 반환을 원래 지시와 같은 금액·계좌로 재실행합니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CoreRefundResponse retry(String actor, String key, String instructionId, CoreRefundRetryRequest body) {
        if (body == null || body.reason() == null || body.reason().isBlank() || body.expectedStatus() == null
            || !Set.of("FAILED", "PENDING", "SUCCEEDED").contains(body.expectedStatus())) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "운영 사유와 확인한 반환 상태를 입력해주세요.");
        }
        return process(actor, key, instructionId, body);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 새 반환과 재시도에 같은 잠금 순서와 전액 반환 조건을 적용합니다.
     */
    private CoreRefundResponse process(String actor, String key, String instructionId, CoreRefundRetryRequest retry) {
        long refundId = parseRefundId(instructionId);
        if (actor == null || actor.isBlank() || key == null || key.isBlank() || key.length() > 100) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "인증 주체와 1~100자 요청 키가 필요합니다.");
        }
        LocalDateTime requestedAt = utcNow();
        String retryHash = retry == null ? null : CoreDepositService.hash(retry.reason(), retry.expectedStatus());
        var saved = refunds.lockOperation(CoreDepositService.hash(actor), CoreDepositService.hash(key), refundId, retryHash, requestedAt);
        if (saved.refundId() != refundId || !Objects.equals(saved.retryPayloadHash(), retryHash)) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 요청 키가 다른 반환 지시에 사용됐습니다.");
        }
        // 이미 확정된 결과는 계좌가 나중에 동결돼도 돌려준다. 새로 자금을 움직이지 않는다.
        var existing = refunds.findResult(refundId, false);
        if (existing.isPresent() && (retry == null || "SUCCEEDED".equals(existing.get().status()))) {
            return replay(existing.get());
        }

        if (retry != null && existing.isEmpty()) {
            throw new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "재시도할 반환 기록이 없습니다.");
        }
        Facts targets = refunds.findFacts(refundId, false).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "반환 지시가 존재하지 않습니다."));
        if (targets.orderId() == null || targets.depositId() == null || targets.fundId() == null) {
            throw blocked("REFUND_NOT_ALLOCATED", "반환 지시에 원결제·주문·입금 재원이 모두 연결되어 있어야 합니다.");
        }
        // 지급과 동일한 순서로 주문 → 입금 → 작은 계좌 ID부터 잠근다.
        // 지급이 같은 주문을 먼저 잡았다면 지급의 최종 상태가 기록될 때까지 여기서 기다린다.
        if (!locks.lockOrder(targets.orderId()) || !locks.lockDeposit(targets.depositId())) {
            throw changed();
        }
        existing = refunds.findResult(refundId, true);
        if (existing.isPresent() && (retry == null || "SUCCEEDED".equals(existing.get().status()))) {
            return replay(existing.get());
        }
        // 새 요청과 달리 재시도는 잠금 안에서 확인한 기존 실패 기록이 필수다.
        CoreRefundResponse original = retry == null ? null : existing.orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "재시도할 반환 기록이 없습니다."));
        if (original != null && !"FAILED".equals(original.status())) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "REFUND_PENDING", "반환 결과를 먼저 조회해주세요.");
        }
        if (original != null && !original.status().equals(retry.expectedStatus())) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "REFUND_STATUS_CHANGED", "확인한 반환 상태와 현재 상태가 다릅니다.");
        }
        long targetAccount = returnAccount(targets.pgId(), false);
        lockAccounts(targets.fundId(), targetAccount);
        Facts facts = refunds.findFacts(refundId, true).orElseThrow(this::changed);
        if (!sameTargets(targets, facts) || returnAccount(facts.pgId(), true) != targetAccount) {
            throw changed();
        }

        if (!"APPROVED".equals(facts.approval())) {
            throw blocked("REFUND_NOT_APPROVED", "정산계가 승인한 반환만 처리할 수 있습니다.");
        }
        if (!facts.linked() || facts.allocated() == null) {
            throw blocked("REFUND_NOT_ALLOCATED", "대사 완료된 원결제의 입금 재원을 확인할 수 없습니다.");
        }
        if (facts.amount().compareTo(facts.allocated()) != 0) {
            throw blocked("REFUND_AMOUNT_MISMATCH", "원결제에 배정된 금액의 전액만 반환할 수 있습니다.");
        }
        if (original != null) {
            verifyOriginal(facts, targetAccount, original);
        }
        return returnFunds(facts, targetAccount, requestedAt, original != null);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 원결제·금액·계좌가 실패 당시와 같고 기존 반환 원장이 없는지 확인합니다.
     */
    private void verifyOriginal(Facts facts, long targetAccount, CoreRefundResponse original) {
        if (!Long.toString(facts.paymentId()).equals(original.paymentRecordId())
            || !Long.toString(facts.depositId()).equals(original.depositId())
            || !Long.toString(facts.fundId()).equals(original.fromAccountId())
            || !Long.toString(targetAccount).equals(original.toAccountId())
            || facts.amount().compareTo(new BigDecimal(original.amount())) != 0
            || refunds.hasLedger(facts.refundId())) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "ORIGINAL_REFUND_CONFLICT",
                "기존 반환의 금액·계좌·결제 또는 원장을 먼저 확인해주세요.");
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 ID를 검증하고 현재 인증 주체가 요청했던 반환만 조회합니다.
     */
    public CoreRefundResponse getByInstruction(String actor, String instructionId) {
        long refundId = parseRefundId(instructionId);
        // 다른 요청자의 반환과 존재하지 않는 반환은 동일하게 404로 응답한다.
        return refunds.findByInstruction(refundId, CoreDepositService.hash(actor)).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "조회 가능한 반환 결과가 없습니다."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 은행 운영자에게 반환 한 건을 보여줍니다.
     */
    public CoreRefundResponse getDetail(String id) {
        return refunds.findResult(parseRefundId(id), false).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "반환 결과가 존재하지 않습니다."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 검색 조건을 검증하고 같은 DB 시점의 전체 건수와 반환 목록을 읽습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CoreRefundListResponse getList(String page, String size, String status,
                                         String from, String to, String depositId, String pgId) {
        var query = CoreMovementListQuery.parse(page, size, status, from, to, depositId, pgId);
        return refunds.findPage(new CoreRefundRepository.RefundFilter(query.status(), query.from(),
            query.to(), query.depositId(), query.pgId()), query.page(), query.size());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 기존 지급을 확인한 뒤 해당 결제의 예약 취소·잔액·반환 결과·원장을 함께 기록합니다.
     */
    private CoreRefundResponse returnFunds(Facts facts, long targetAccount, LocalDateTime requestedAt, boolean retry) {
        BigDecimal release = BigDecimal.ZERO;
        int cancelCount = 0;
        for (var payout : refunds.lockOrderPayouts(facts.orderId())) {
            if ("PAID".equals(payout.status()) || "SUCCEEDED".equals(payout.transferStatus()) || payout.hasLedger()) {
                throw blocked("REFUND_ALREADY_PAID", "이 주문의 지급 내역이 있어 전액 반환할 수 없습니다.");
            }
            if (payout.transferStatus() != null && !"FAILED".equals(payout.transferStatus())) {
                throw new CoreDepositException(HttpStatus.CONFLICT, "PAYOUT_PENDING", "지급 결과가 확정될 때까지 반환할 수 없습니다.");
            }
            if (CANCELABLE_PAYOUTS.contains(payout.status())) {
                cancelCount++;
            }
            if ("RESERVED".equals(payout.status())) {
                if (!Objects.equals(payout.paymentId(), facts.paymentId())
                    || payout.depositId() != facts.depositId() || payout.fundId() != facts.fundId()) {
                    throw changed();
                }
                release = release.add(payout.reserved());
            }
        }
        if (release.compareTo(facts.amount()) > 0) {
            throw changed();
        }

        LocalDateTime completedAt = utcNow();
        if (refunds.cancelOrderPayouts(facts.orderId()) != cancelCount) {
            throw changed();
        }
        if (!refunds.returnDepositFunds(facts.depositId(), facts.amount(), release)
            || !refunds.debitFund(facts.fundId(), facts.amount(), release, completedAt)) {
            // 이번 반환의 재원이 부족하면 위에서 취소했던 지시도 모두 원래 상태로 돌아간다.
            throw blocked("REFUND_INSUFFICIENT_FUNDS", "반환할 입금 재원이나 출금 계좌 잔액이 부족합니다.");
        }

        String hash = CoreDepositService.hash(Long.toString(facts.refundId()), Long.toString(facts.paymentId()),
            Long.toString(facts.depositId()), Long.toString(facts.fundId()), Long.toString(targetAccount),
            facts.amount().toPlainString());
        if (!refunds.creditPg(targetAccount, facts.pgId(), facts.amount(), completedAt)
            || !(retry ? refunds.completeRetry(facts.refundId(), completedAt)
                       : refunds.recordBankReturn(facts, targetAccount, hash, requestedAt, completedAt))
            || !refunds.insertLedger(facts.refundId(), facts.fundId(), "DEBIT", facts.amount(), completedAt)
            || !refunds.insertLedger(facts.refundId(), targetAccount, "CREDIT", facts.amount(), completedAt)) {
            // 잔액이나 원장 중 한 곳이라도 실패하면 반환과 요청 키 기록까지 모두 롤백한다.
            throw changed();
        }
        return refunds.findResult(facts.refundId(), true).orElseThrow(this::changed);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환을 받을 계좌를 해당 PG의 유일한 활성 등록 계좌로 제한합니다.
     */
    private long returnAccount(String pgId, boolean lock) {
        var accounts = refunds.activeReturnAccounts(pgId, lock);
        if (accounts.size() != 1) {
            throw blocked("PG_RETURN_ACCOUNT_UNAVAILABLE", "해당 PG의 활성 반환 계좌가 한 곳으로 확인되어야 합니다.");
        }
        return accounts.getFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 두 계좌가 다를 때 작은 계좌 ID부터 한 행씩 잠급니다.
     */
    private void lockAccounts(long fund, long account) {
        if (fund == account || accounts.lockAccount(Math.min(fund, account)).isEmpty()
            || accounts.lockAccount(Math.max(fund, account)).isEmpty()) {
            throw changed();
        }
    }

    private boolean sameTargets(Facts initial, Facts latest) {
        return initial.paymentId() == latest.paymentId() && Objects.equals(initial.orderId(), latest.orderId())
            && Objects.equals(initial.depositId(), latest.depositId()) && Objects.equals(initial.fundId(), latest.fundId())
            && Objects.equals(initial.pgId(), latest.pgId());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 성공한 반환은 기존 결과를 돌려주고 확정되지 않았거나 실패한 기존 결과는 재집행하지 않습니다.
     */
    private CoreRefundResponse replay(CoreRefundResponse existing) {
        if ("SUCCEEDED".equals(existing.status())) {
            return existing;
        }
        throw new CoreDepositException(HttpStatus.CONFLICT, "REFUND_EXISTS", "기존 반환의 상태를 먼저 확인해주세요.");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 숫자 문자열로 받은 반환 ID를 DB의 양수 BIGINT로 검증합니다.
     */
    private long parseRefundId(String id) {
        if (id != null && id.matches("[0-9]+")) {
            try {
                long value = Long.parseLong(id);
                if (value > 0) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // BIGINT 범위를 넘긴 숫자도 아래에서 입력 오류로 처리한다.
            }
        }
        throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "반환 ID는 BIGINT 범위의 양의 정수 문자열이어야 합니다.");
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private CoreDepositException changed() {
        return new CoreDepositException(HttpStatus.CONFLICT, "REFUND_CONFLICT", "반환 지시나 재원 상태를 다시 확인해주세요.");
    }

    private CoreDepositException blocked(String code, String message) {
        return new CoreDepositException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }
}
