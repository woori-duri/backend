/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 지급 실행·같은 계좌 묶음 송금·확정 실패 재시도·조회 규칙과 지급 기준 시각을 적용합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.corebank.dto.CoreTransferListResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferRetryRequest;
import com.woori.wooriduri.corebank.service.CorePayoutValidationService.ValidatedPayout;
import com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository;
import com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository.PayoutFacts;
import com.woori.wooriduri.corebank.repository.CoreTransferRepository;
import com.woori.wooriduri.corebank.repository.CoreTransferRepository.TransferFilter;

@Service
public class CoreTransferService {
    private static final Set<String> TRANSFER_STATUSES = Set.of("PENDING", "SUCCEEDED", "FAILED");
    private final CoreTransferRepository transfers;
    private final CorePayoutReservationService reservations;
    private final CorePayoutValidationRepository payouts;
    private final CorePayoutValidationService validation;

    public CoreTransferService(CoreTransferRepository transfers, CorePayoutReservationService reservations,
                               CorePayoutValidationRepository payouts, CorePayoutValidationService validation) {
        this.transfers = transfers;
        this.reservations = reservations;
        this.payouts = payouts;
        this.validation = validation;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 작업이 끝날 때까지 지급 예정일을 실제 시각 대신 지정한 UTC 시각으로 검사합니다.
     */
    public <T> T withPayoutAsOf(LocalDateTime asOf, Supplier<T> action) {
        return payouts.withPayoutAsOf(asOf, action);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시 ID 하나로 한 수취인에 대한 모의 계정계 이체를 확정합니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CoreTransferResponse execute(String actor, String key, String instructionId) {
        long payoutId = parsePayoutId(instructionId);
        LocalDateTime requestedAt = utcNow();
        lockOperation(actor, key, payoutId, null, requestedAt);
        var facts = reservations.lockPayout(payoutId);
        if (facts.existingTransferStatus() != null) {
            // 지급 지시 ID가 이체의 기본 키이므로 다른 요청 키로 호출해도 성공 지급은 한 건이다.
            if (!"SUCCEEDED".equals(facts.existingTransferStatus())) {
                throw new CoreDepositException(HttpStatus.CONFLICT, "TRANSFER_EXISTS", "기존 이체의 처리 상태를 먼저 확인해주세요.");
            }
            return transfers.findLockedTransfer(payoutId).orElseThrow(this::transferConflict);
        }

        if ("SCHEDULED".equals(facts.instructionStatus())) {
            // 이 요청이 새로 확보한 예약도 같은 트랜잭션에 속한다.
            // 먼저 확정된 예약은 그대로 사용하며, 이후 오류가 나면 이번 트랜잭션의 변경만 되돌아간다.
            reservations.reserveLocked(facts);
            facts = payouts.findLockedByPayoutId(payoutId).orElseThrow(this::transferConflict);
        }
        return settle(validation.validateReserved(facts), requestedAt, false);
    }

    /** 묶음 송금 결과: 묶음 번호(새로 보낸 것이 없으면 null), 이번에 보낸 지급 지시 수와 합계. */
    public record BatchResult(Long batchId, int paidCount, BigDecimal amount) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 같은 출금 계좌에서 같은 수취 계좌로 가는 지급 지시를 한 트랜잭션에서 한 번에 송금합니다. 잔액은 합계로 한 번만 바꾸고, 지급 지시마다 요청 키·예약·검증·건별 이체·차변/대변 원장은 그대로 남깁니다. 한 건이라도 막히면 묶음 전체가 되돌아갑니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BatchResult executeBatch(String actor, String keyPrefix, List<Long> payoutIds) {
        LocalDateTime requestedAt = utcNow();
        var approved = new ArrayList<ValidatedPayout>();
        for (long payoutId : payoutIds) {
            lockOperation(actor, keyPrefix + payoutId, payoutId, null, requestedAt);
            var facts = reservations.lockPayout(payoutId);
            if (facts.existingTransferStatus() != null) {
                if (!"SUCCEEDED".equals(facts.existingTransferStatus())) {
                    throw new CoreDepositException(HttpStatus.CONFLICT, "TRANSFER_EXISTS", "기존 이체의 처리 상태를 먼저 확인해주세요.");
                }
                continue; // 이미 보낸 지급은 다시 보내지 않는다.
            }
            if ("SCHEDULED".equals(facts.instructionStatus())) {
                reservations.reserveLocked(facts);
                facts = payouts.findLockedByPayoutId(payoutId).orElseThrow(this::transferConflict);
            }
            approved.add(validation.validateReserved(facts));
        }
        if (approved.isEmpty()) {
            return new BatchResult(null, 0, BigDecimal.ZERO);
        }
        long from = approved.getFirst().fromAccountId();
        long to = approved.getFirst().toAccountId();
        if (approved.stream().anyMatch(p -> p.fromAccountId() != from || p.toAccountId() != to)) {
            throw new IllegalStateException("묶음 송금은 출금·수취 계좌가 같은 지급 지시만 담을 수 있습니다.");
        }
        BigDecimal total = approved.stream().map(ValidatedPayout::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        LocalDateTime completedAt = utcNow();
        BigDecimal fromBalance = transfers.lockBalance(from);
        BigDecimal toBalance = transfers.lockBalance(to);
        // 계좌 잔액은 합계로 한 번만 바뀐다.
        if (!transfers.debitHeldFunds(from, total, completedAt) || !transfers.creditRecipient(to, total, completedAt)) {
            throw transferConflict();
        }
        long batchId = transfers.insertBatch(from, to, approved.size(), total, requestedAt, completedAt);
        for (var payout : approved) {
            if (!transfers.consumeDepositReservation(payout.depositId(), payout.amount())
                || !transfers.markPaid(payout.payoutId(), payout.amount())) {
                throw transferConflict();
            }
            String payloadHash = CoreDepositService.hash(Long.toString(payout.payoutId()), Long.toString(payout.depositId()),
                Long.toString(from), Long.toString(to), payout.amount().toPlainString());
            transfers.insertCompleted(payout, payloadHash, requestedAt, completedAt);
            transfers.insertBatchItem(batchId, payout.payoutId());
            // 원장은 지급 지시마다 남기고, 잔액은 묶음 안에서 순서대로 이어 계산한다. 마지막 줄이 실제 잔액과 같다.
            fromBalance = fromBalance.subtract(payout.amount());
            toBalance = toBalance.add(payout.amount());
            transfers.insertLedgerWithBalance(payout.payoutId(), from, "DEBIT", payout.amount(), fromBalance, completedAt);
            transfers.insertLedgerWithBalance(payout.payoutId(), to, "CREDIT", payout.amount(), toBalance, completedAt);
        }
        return new BatchResult(batchId, approved.size(), total);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 실패가 확정된 지급만 원래의 금액과 계좌로 다시 실행합니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CoreTransferResponse retry(String actor, String key, String instructionId, CoreTransferRetryRequest body) {
        long payoutId = parsePayoutId(instructionId);
        if (body == null || body.reason() == null || body.reason().isBlank()
            || body.expectedStatus() == null || !TRANSFER_STATUSES.contains(body.expectedStatus())) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                "운영 사유와 확인한 이체 상태를 입력해주세요.");
        }
        String payloadHash = CoreDepositService.hash(body.reason(), body.expectedStatus());
        LocalDateTime requestedAt = utcNow();
        lockOperation(actor, key, payoutId, payloadHash, requestedAt);
        var facts = reservations.lockPayout(payoutId);
        var original = transfers.findLockedTransfer(payoutId).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "재시도할 이체 기록이 없습니다."));
        if ("SUCCEEDED".equals(original.status())) {
            // 응답을 놓친 재호출도 이미 확정된 결과만 돌려준다. 차수와 잔액은 손대지 않는다.
            return original;
        }
        if ("PENDING".equals(original.status())) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "TRANSFER_PENDING",
                "결과가 확정되지 않았습니다. 먼저 지급 상태를 조회해주세요.");
        }
        if (!"FAILED".equals(original.status()) || !original.status().equals(body.expectedStatus())) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "TRANSFER_STATUS_CHANGED",
                "확인한 지급 상태와 현재 상태가 다릅니다. 다시 조회해주세요.");
        }
        verifyOriginalTransfer(facts, original);
        if ("SCHEDULED".equals(facts.instructionStatus())) {
            // 이전에 확정된 예약이 없으면 최신 조건을 검사하고 이번 트랜잭션에서 예약한다.
            reservations.reserveApproved(validation.validateFailedRetry(facts, false));
            facts = payouts.findLockedByPayoutId(payoutId).orElseThrow(this::transferConflict);
        }
        return settle(validation.validateFailedRetry(facts, true), requestedAt, true);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 같은 정산 주체가 요청 키를 다른 지급·재시도 내용으로 재사용하지 못하게 합니다.
     */
    private void lockOperation(String actor, String key, long payoutId, String retryHash, LocalDateTime requestedAt) {
        if (actor == null || actor.isBlank() || key == null || key.isBlank() || key.length() > 100) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "인증 주체와 1~100자 요청 키가 필요합니다.");
        }
        // 요청 키 → 주문·입금·계좌·지급 지시 순서로 잠근다. 인증 주체와 사유 원문은 남기지 않는다.
        var saved = transfers.lockRequest(CoreDepositService.hash(actor), CoreDepositService.hash(key),
            payoutId, retryHash, requestedAt);
        if (saved.payoutId() != payoutId || !Objects.equals(saved.retryPayloadHash(), retryHash)) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 요청 키가 다른 지급 작업에 사용됐습니다.");
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 원래 이체의 금액·계좌 또는 원장 기록이 의심스러우면 다시 지급하지 않습니다.
     */
    private void verifyOriginalTransfer(PayoutFacts facts, CoreTransferResponse original) {
        if (!Long.toString(facts.depositId()).equals(original.depositId())
            || !Long.toString(facts.fromAccountId()).equals(original.fromAccountId())
            || !Long.toString(facts.toAccountId()).equals(original.toAccountId())
            || facts.amount().compareTo(new BigDecimal(original.amount())) != 0
            || transfers.hasLedger(facts.payoutId())) {
            throw new CoreDepositException(HttpStatus.CONFLICT, "ORIGINAL_TRANSFER_CONFLICT",
                "원래 이체 기록과 현재 지급 지시 또는 원장을 확인해주세요.");
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 신규와 재시도 지급의 잔액·예약액·결과·원장을 한 트랜잭션에 확정합니다.
     */
    private CoreTransferResponse settle(ValidatedPayout approved, LocalDateTime requestedAt, boolean retry) {
        long payoutId = approved.payoutId();
        LocalDateTime completedAt = utcNow();
        if (!transfers.debitHeldFunds(approved.fromAccountId(), approved.amount(), completedAt)
            || !transfers.creditRecipient(approved.toAccountId(), approved.amount(), completedAt)
            || !transfers.consumeDepositReservation(approved.depositId(), approved.amount())
            || !transfers.markPaid(payoutId, approved.amount())) {
            throw transferConflict();
        }
        if (retry) {
            // 최초 접수 정보는 남기고 실패 행의 상태와 실행 차수만 최신 성공 결과로 바꾼다.
            if (!transfers.completeRetry(payoutId, completedAt)) {
                throw transferConflict();
            }
        } else {
            String payloadHash = CoreDepositService.hash(Long.toString(payoutId), Long.toString(approved.depositId()),
                Long.toString(approved.fromAccountId()), Long.toString(approved.toAccountId()),
                approved.amount().toPlainString());
            transfers.insertCompleted(approved, payloadHash, requestedAt, completedAt);
        }
        // 원장 중 한 곳이 실패하면 잔액과 차수, 이번에 저장한 요청 키도 함께 되돌아간다.
        if (!transfers.insertLedger(payoutId, approved.fromAccountId(), "DEBIT", approved.amount(), completedAt)
            || !transfers.insertLedger(payoutId, approved.toAccountId(), "CREDIT", approved.amount(), completedAt)) {
            throw transferConflict();
        }
        return transfers.findLockedTransfer(payoutId).orElseThrow(this::transferConflict);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시 ID와 인증 주체의 요청 기록으로 저장된 이체를 조회합니다.
     */
    public CoreTransferResponse getByInstruction(String actor, String instructionId) {
        long payoutId = parsePayoutId(instructionId);
        // 다른 주체의 지급 기록과 존재하지 않는 기록은 같은 404로 응답한다.
        return transfers.findByInstruction(payoutId, CoreDepositService.hash(actor)).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "조회 가능한 지급 결과가 없습니다."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 지시 ID를 확인하고 해당 이체의 상세 정보를 읽습니다.
     */
    public CoreTransferResponse getDetail(String instructionId) {
        return transfers.findDetail(parsePayoutId(instructionId)).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "지급 결과가 존재하지 않습니다."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 목록의 페이지·상태·기간·입금·PG 조건을 검증하고 이체를 조회합니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CoreTransferListResponse getList(String page, String size, String status,
                                            String from, String to, String depositId, String pgId) {
        var query = CoreMovementListQuery.parse(page, size, status, from, to, depositId, pgId);
        // 전체 건수와 페이지 목록을 같은 읽기 트랜잭션에서 조회한다.
        return transfers.findPage(new TransferFilter(query.status(), query.from(), query.to(), query.depositId(), query.pgId()),
            query.page(), query.size());
    }

    private long parsePayoutId(String id) {
        return CoreMovementListQuery.parsePositiveId(id, "지급 지시 ID");
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private CoreDepositException transferConflict() {
        return new CoreDepositException(HttpStatus.CONFLICT, "TRANSFER_CONFLICT", "지급에 필요한 계좌나 재원 상태를 다시 확인해주세요.");
    }
}
