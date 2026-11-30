/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 인증된 모의 은행 어댑터의 실제 합산 입금 요청을 받습니다.
 */
package com.woori.wooriduri.corebank.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreDepositService;

@RestController // 객체를 JSON 응답으로 반환하는 API 컨트롤러다.
@RequestMapping("/api/core/deposits") // 아래 POST와 합쳐 POST /api/core/deposits가 된다.
public class CoreDepositController {
    private final CoreDepositService service;
    // Spring이 실제 업무를 담당하는 서비스를 생성자에 연결한다(의존성 주입).
    public CoreDepositController(CoreDepositService service) { this.service = service; }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 어댑터 권한 확인 후 요청 키와 합산 입금 본문을 서비스에 전달합니다.
     */
    @PostMapping // 명세의 성공 코드는 신규·재전송 모두 200이다. 201을 임의로 사용하지 않는다.
    public CoreDepositResponse receive(
        @RequestHeader(value = "Idempotency-Key", required = false) String key,
        @RequestBody CoreDepositCreateRequest body, HttpServletRequest request) {
        // 로그인 모듈이 검증한 사용자만 신뢰한다. 임의의 Authorization 헤더가 인증을 대신하지 않는다.
        if (request.getUserPrincipal() == null) throw new CoreDepositException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        if (!request.isUserInRole("SIMULATED_BANK_ADAPTER")) throw new CoreDepositException(HttpStatus.FORBIDDEN, "FORBIDDEN", "모의 은행 어댑터 권한이 필요합니다.");
        // 동일 인증 주체의 키를 구분한다. PG 식별자는 어댑터가 확인한 송금 사실의 속성이다.
        // 인증 연동 시 임의 사용자가 이 역할을 받지 않도록 하고, 어댑터별 PG 범위 정책을 확정해야 한다.
        return service.receive(request.getUserPrincipal().getName(), key, body);
    }
}
