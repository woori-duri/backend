/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 원장 조회의 입력과 대상 계좌를 확인합니다.
 */
package com.woori.wooriduri.corebank.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.woori.wooriduri.corebank.dto.CoreLedgerEntryResponse;
import com.woori.wooriduri.corebank.dto.CoreLedgerListResponse;
import com.woori.wooriduri.corebank.repository.CoreLedgerRepository;

@Service
public class CoreLedgerService {
    private final CoreLedgerRepository ledger;

    public CoreLedgerService(CoreLedgerRepository ledger) {
        this.ledger = ledger;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 계좌의 원장 목록을 같은 DB 시점에서 읽습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CoreLedgerListResponse getAccountEntries(String id, String page, String size,
                                                   String from, String to, String side) {
        long accountId = CoreMovementListQuery.parsePositiveId(id, "계좌 ID");
        var query = CoreMovementListQuery.parse(page, size, null, from, to, null, null);
        if (side != null && !"DEBIT".equals(side) && !"CREDIT".equals(side)) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "원장 방향은 DEBIT 또는 CREDIT이어야 합니다.");
        }
        // 없는 계좌와 아직 돈이 움직인 기록이 없는 계좌를 구별한다.
        if (!ledger.accountExists(accountId)) {
            throw new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "계좌가 존재하지 않습니다.");
        }
        return ledger.findEntries(accountId, null, null, null, query.page(), query.size(), query.from(), query.to(), side);
    }

    /** 여러 계좌의 원장을 조회하고, 입력된 식별자만 검색 조건에 적용한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CoreLedgerListResponse getEntries(String page, String size, String accountId, String depositId,
                                             String payoutId, String refundId, String from, String to) {
        var query = CoreMovementListQuery.parse(page, size, null, from, to, null, null);
        // 전체 목록은 검색 결과가 없으면 빈 페이지를 돌려준다.
        return ledger.findEntries(optionalId(accountId, "계좌 ID"), optionalId(depositId, "입금 ID"),
            optionalId(payoutId, "지급 ID"), optionalId(refundId, "반환 ID"),
            query.page(), query.size(), query.from(), query.to(), null);
    }

    /** 원장 ID 형식이 잘못되면 400, 올바른 ID에 해당하는 기록이 없으면 404를 반환한다. */
    public CoreLedgerEntryResponse getEntry(String id) {
        long entryId = CoreMovementListQuery.parsePositiveId(id, "원장 ID");
        return ledger.findEntry(entryId).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "원장 기록이 존재하지 않습니다."));
    }

    private Long optionalId(String value, String label) {
        // 생략하면 필터를 건너뛰고, 제공된 값은 양의 정수인지 검사한다.
        return value == null ? null : CoreMovementListQuery.parsePositiveId(value, label);
    }
}
