/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 입금 조회 HTTP 요청과 오류 응답을 처리합니다.
 */
package com.woori.wooriduri.corebank.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;
import com.woori.wooriduri.corebank.dto.CoreDepositAllocationResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreDepositQueryService;

// API 요청을 받는 클래스다. 반환한 응답 객체는 Spring이 JSON으로 변환한다.
@RestController
// 공통 주소다. 아래 /{id}와 합쳐 최종 요청 주소가 된다.
@RequestMapping("/api/core/deposits")
public class CoreDepositQueryController {
    // 컨트롤러는 SQL을 직접 실행하지 않고 입금 조회 업무를 서비스에 맡긴다.
    // final: 생성자에서 연결한 서비스 참조를 이후 다른 객체로 바꾸지 않는다.
    private final CoreDepositQueryService service;

    // Spring이 서비스 객체를 생성자에 전달한다(의존성 주입). 전달받은 객체를 아래 필드에 저장한다.
    public CoreDepositQueryController(CoreDepositQueryService service) {
        this.service = service;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 인증된 은행 운영자의 입금 상세 조회 요청을 처리합니다.
     */
    // GET은 정보를 조회하는 HTTP 요청 방식이다.
    // 최종 주소: GET /api/core/deposits/1 → 내부 ID가 1인 입금 상세 조회.
    // 1은 은행 거래번호가 아니라 DB 내부 입금 식별자(deposit_id)다.
    @GetMapping("/{id}")
    // public: 공개 메서드 / getDeposit: Java 메서드 이름 / CoreDepositResponse: 성공 시 반환할 입금 정보 타입.
    // @PathVariable("id"): 주소의 {id}를 String id에 담는다. /1이면 문자열 "1"이 들어온다.
    // HttpServletRequest: 요청 정보 객체. 여기서는 인증된 사용자와 권한을 확인하는 데 사용한다.
    public CoreDepositResponse getDeposit(@PathVariable("id") String id, HttpServletRequest request) {
        requireOperator(request);
        // 3. 인증·권한을 통과하면 ID를 서비스로 전달한다. 서비스 → Repository → DB 순서로 조회한다.
        // return: 조회 결과를 반환한다. 성공하면 Spring이 HTTP 200의 JSON 응답으로 보낸다.
        // 서비스에서 ID 형식 오류나 입금 없음 예외가 발생하면 각각 400·404로 처리된다.
        return service.getDeposit(id);
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 모의 은행 어댑터가 거래번호로 입금 처리 결과를 확인합니다.
     */
    @GetMapping("/by-reference")
    public CoreDepositResponse byReference(
            @org.springframework.web.bind.annotation.RequestParam(name = "bank_transaction_ref", required = false) String reference,
            HttpServletRequest request) {
        // 요청자가 보낸 이름 대신 서버가 인증한 사용자 이름으로 조회 범위를 결정한다.
        var principal = request.getUserPrincipal();
        if (principal == null) {
            throw new CoreDepositException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        if (!request.isUserInRole("SIMULATED_BANK_ADAPTER")) {
            throw new CoreDepositException(HttpStatus.FORBIDDEN, "FORBIDDEN", "모의 은행 어댑터 권한이 필요합니다.");
        }
        return service.getByReference(reference, principal.getName());
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 은행 운영자에게 합산 입금이 어떤 결제에 배정됐는지 보여줍니다.
     */
    @GetMapping("/{id}/allocations")
    public CoreDepositAllocationResponse getAllocations(@PathVariable("id") String id, HttpServletRequest request) {
        // 입금 상세 조회와 같은 운영자 권한을 확인한 뒤 DB 조회를 시작한다.
        requireOperator(request);
        return service.getAllocations(id);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 인증된 은행 운영자만 계정계 입금 상세와 귀속 내역을 조회하도록 제한합니다.
     */
    private void requireOperator(HttpServletRequest request) {
        // 헤더에 토큰이나 역할 문자열이 있다고 신뢰하면 안 된다.
        // 로그인 모듈이 검증한 사용자와 역할을 Servlet 인증 컨텍스트에 연결해야 한다.
        // 현재 로그인 모듈은 미구현이므로 실제 익명 요청은 401로 차단된다.
        // 1. getUserPrincipal()은 인증된 사용자를 가져온다. null이면 인증된 사용자가 없다는 뜻이다.
        // 이 코드는 직접 로그인하거나 토큰을 검증하는 코드가 아니라, 앞에서 인증됐는지 확인하는 코드다.
        if (request.getUserPrincipal() == null) {
            // throw: 즉시 처리를 중단한다. 입금 조회까지 진행하지 않는다.
            // CoreDepositQueryExceptionHandler가 이 예외를 HTTP 401과 JSON 오류 응답으로 바꾼다.
            throw new CoreDepositException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        // 2. 인증된 사용자라도 BANK_OPERATOR(은행 운영자) 역할이 있어야 한다.
        // !는 반대라는 뜻이다. 즉, 운영자 역할이 없으면 아래에서 403(권한 없음)을 발생시킨다.
        if (!request.isUserInRole("BANK_OPERATOR")) {
            throw new CoreDepositException(HttpStatus.FORBIDDEN, "FORBIDDEN", "은행 운영자 권한이 필요합니다.");
        }
    }
}
