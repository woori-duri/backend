/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 은행 운영자의 원장 조회 요청을 받습니다.
 */
package com.woori.wooriduri.corebank.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.woori.wooriduri.corebank.dto.CoreLedgerEntryResponse;
import com.woori.wooriduri.corebank.dto.CoreLedgerListResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreLedgerService;

@RestController
public class CoreLedgerController {
    private final CoreLedgerService ledger;

    public CoreLedgerController(CoreLedgerService ledger) {
        this.ledger = ledger;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 은행 운영자만 한 계좌의 거래 장부를 페이지별로 조회할 수 있게 합니다.
     */
    @GetMapping("/api/core/accounts/{id}/ledger-entries")
    public CoreLedgerListResponse accountEntries(@PathVariable("id") String id,
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "entry_side", required = false) String side,
            HttpServletRequest request) {
        requireOperator(request);
        return ledger.getAccountEntries(id, page, size, from, to, side);
    }

    /** 운영자가 계좌 전체에서 원장을 찾고, 필요한 경우 거래 번호로 범위를 좁힌다. */
    @GetMapping("/api/core/ledger-entries")
    public CoreLedgerListResponse entries(
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size,
            @RequestParam(name = "account_id", required = false) String accountId,
            @RequestParam(name = "deposit_id", required = false) String depositId,
            @RequestParam(name = "payout_id", required = false) String payoutId,
            @RequestParam(name = "refund_id", required = false) String refundId,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            HttpServletRequest request) {
        requireOperator(request);
        return ledger.getEntries(page, size, accountId, depositId, payoutId, refundId, from, to);
    }

    /** 은행 운영자가 원장 ID로 기록 한 행을 확인한다. */
    @GetMapping("/api/core/ledger-entries/{id}")
    public CoreLedgerEntryResponse entry(@PathVariable("id") String id, HttpServletRequest request) {
        requireOperator(request);
        return ledger.getEntry(id);
    }

    private void requireOperator(HttpServletRequest request) {
        // 서버가 이미 인증한 사용자인지 확인하고, 은행 운영자 역할이 있을 때만 읽는다.
        if (request.getUserPrincipal() == null) {
            throw new CoreDepositException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        if (!request.isUserInRole("BANK_OPERATOR")) {
            throw new CoreDepositException(HttpStatus.FORBIDDEN, "FORBIDDEN", "은행 운영자 권한이 필요합니다.");
        }
    }
}
