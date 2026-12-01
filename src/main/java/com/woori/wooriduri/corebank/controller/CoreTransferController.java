/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 지급 실행·재시도와 정산계·은행 운영자의 지급 이체 조회를 처리합니다.
 */
package com.woori.wooriduri.corebank.controller;

import java.security.Principal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.woori.wooriduri.corebank.dto.CoreTransferListResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferRequest;
import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferRetryRequest;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreTransferService;

@RestController
@RequestMapping("/api/core/transfers")
public class CoreTransferController {
    private final CoreTransferService service;

    public CoreTransferController(CoreTransferService service) {
        this.service = service;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 인증·정산 내부 역할을 확인하고 지급 지시를 실행합니다.
     */
    @PostMapping
    public CoreTransferResponse execute(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                        @RequestBody CoreTransferRequest body, HttpServletRequest request) {
        return service.execute(requireRole(request, "SETTLEMENT_INTERNAL", "정산 내부 처리 권한이 필요합니다.").getName(), key, body.payoutId());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 정산계 내부 권한을 검사하고 확정 실패 지급의 재시도를 요청합니다.
     */
    @PostMapping("/{id}/retry")
    public CoreTransferResponse retry(@PathVariable("id") String payoutId,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @RequestBody CoreTransferRetryRequest body, HttpServletRequest request) {
        var actor = requireRole(request, "SETTLEMENT_INTERNAL", "정산 내부 처리 권한이 필요합니다.");
        return service.retry(actor.getName(), key, payoutId, body);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 정산계가 자신이 요청한 지급의 상태와 결과를 지급 지시 ID로 조회합니다.
     */
    @GetMapping("/by-instruction")
    public CoreTransferResponse getByInstruction(
            @RequestParam(name = "payout_id", required = false) String payoutId, HttpServletRequest request) {
        // 지급 요청의 키를 다시 받을 필요 없이 인증 주체와 지급 지시 번호로 결과를 찾는다.
        return service.getByInstruction(requireRole(request, "SETTLEMENT_INTERNAL", "정산 내부 처리 권한이 필요합니다.").getName(), payoutId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 은행 운영자가 지급 지시 ID로 이체 한 건을 상세 조회합니다.
     */
    @GetMapping("/{id}")
    public CoreTransferResponse getDetail(@PathVariable("id") String payoutId, HttpServletRequest request) {
        requireRole(request, "BANK_OPERATOR", "은행 운영자 권한이 필요합니다.");
        return service.getDetail(payoutId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 은행 운영자의 조건에 맞는 지급 내역을 페이지 단위로 돌려줍니다.
     */
    @GetMapping
    public CoreTransferListResponse getList(
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "deposit_id", required = false) String depositId,
            @RequestParam(name = "pg_id", required = false) String pgId,
            HttpServletRequest request) {
        // 권한을 먼저 확인하고 검색 조건은 서비스에서 검증한다.
        requireRole(request, "BANK_OPERATOR", "은행 운영자 권한이 필요합니다.");
        return service.getList(page, size, status, from, to, depositId, pgId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 서버가 인증한 사용자에게 요청별 역할이 있는지 확인합니다.
     */
    private Principal requireRole(HttpServletRequest request, String role, String forbiddenMessage) {
        // 요청자가 임의로 보낸 헤더 대신 앞단에서 인증한 사용자만 신뢰한다.
        var principal = request.getUserPrincipal();
        if (principal == null) {
            throw new CoreDepositException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        if (!request.isUserInRole(role)) {
            throw new CoreDepositException(HttpStatus.FORBIDDEN, "FORBIDDEN", forbiddenMessage);
        }
        return principal;
    }
}
