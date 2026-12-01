/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 정산계 내부의 승인된 반환을 실행하고 정산계가 자기 반환 결과를 조회하도록 합니다.
 */
package com.woori.wooriduri.corebank.controller;

import java.security.Principal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.woori.wooriduri.corebank.dto.CoreRefundRequest;
import com.woori.wooriduri.corebank.dto.CoreRefundRetryRequest;
import com.woori.wooriduri.corebank.dto.CoreRefundListResponse;
import com.woori.wooriduri.corebank.dto.CoreRefundResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreRefundService;

@RestController
@RequestMapping("/api/core/refunds")
public class CoreRefundController {
    private final CoreRefundService service;

    public CoreRefundController(CoreRefundService service) {
        this.service = service;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 정산계 역할을 확인하고 서버가 인증한 사용자와 반환 지시 ID를 전달합니다.
     */
    @PostMapping
    public CoreRefundResponse execute(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @RequestBody CoreRefundRequest body, HttpServletRequest request) {
        return service.execute(requireRole(request, "SETTLEMENT_INTERNAL", "정산 내부 처리 권한이 필요합니다.").getName(), key, body.refundId());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 정산계 내부 권한으로 확정 실패 반환의 재시도를 요청합니다.
     */
    @PostMapping("/{id}/retry")
    public CoreRefundResponse retry(@PathVariable("id") String id,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @RequestBody CoreRefundRetryRequest body, HttpServletRequest request) {
        var actor = requireRole(request, "SETTLEMENT_INTERNAL", "정산 내부 처리 권한이 필요합니다.");
        return service.retry(actor.getName(), key, id, body);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 정산계가 요청했던 반환의 결과를 지시 ID로 조회합니다.
     */
    @GetMapping("/by-instruction")
    public CoreRefundResponse getByInstruction(
            @RequestParam(name = "refund_id", required = false) String refundId, HttpServletRequest request) {
        // 실행 응답을 못 받았어도 요청 키 대신 이미 가진 반환 지시 ID로 조회할 수 있다.
        return service.getByInstruction(requireRole(request, "SETTLEMENT_INTERNAL", "정산 내부 처리 권한이 필요합니다.").getName(), refundId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 은행 운영자가 반환 ID로 결과 한 건을 확인합니다.
     */
    @GetMapping("/{id}")
    public CoreRefundResponse getDetail(@PathVariable("id") String id, HttpServletRequest request) {
        requireRole(request, "BANK_OPERATOR", "은행 운영자 권한이 필요합니다.");
        return service.getDetail(id);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 은행 운영자가 반환 내역을 조건과 페이지로 나누어 검색합니다.
     */
    @GetMapping
    public CoreRefundListResponse getList(
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "deposit_id", required = false) String depositId,
            @RequestParam(name = "pg_id", required = false) String pgId,
            HttpServletRequest request) {
        // 검색하기 전에 인증과 운영자 역할을 검사한다.
        requireRole(request, "BANK_OPERATOR", "은행 운영자 권한이 필요합니다.");
        return service.getList(page, size, status, from, to, depositId, pgId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 요청 종류에 맞는 역할을 서버의 인증 정보에서 확인합니다.
     */
    private Principal requireRole(HttpServletRequest request, String role, String message) {
        var actor = request.getUserPrincipal();
        if (actor == null) {
            throw new CoreDepositException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        if (!request.isUserInRole(role)) {
            throw new CoreDepositException(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
        }
        return actor;
    }
}
