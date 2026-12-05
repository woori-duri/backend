/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 계좌 상세·목록 조회 HTTP 요청과 오류 응답을 처리합니다.
 */
package com.woori.wooriduri.corebank.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.woori.wooriduri.corebank.dto.CoreAccountListResponse;
import com.woori.wooriduri.corebank.dto.CoreAccountResponse;
import com.woori.wooriduri.corebank.service.CoreAccountQueryException;
import com.woori.wooriduri.corebank.service.CoreAccountQueryService;

// API 요청을 받는 클래스다. 반환한 응답 객체는 Spring이 JSON으로 변환한다.
@RestController
// 공통 주소다. 아래 /{id}와 합쳐 최종 요청 주소가 된다.
@RequestMapping("/api/core/accounts")
public class CoreAccountQueryController {
    // 컨트롤러는 SQL을 직접 실행하지 않고 계좌 조회 업무를 서비스에 맡긴다.
    // final: 생성자에서 연결한 서비스 참조를 이후 다른 객체로 바꾸지 않는다.
    private final CoreAccountQueryService service;

    // Spring이 서비스 객체를 생성자에 전달한다(의존성 주입). 전달받은 객체를 아래 필드에 저장한다.
    public CoreAccountQueryController(CoreAccountQueryService service) {
        this.service = service;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 인증된 은행 운영자의 계좌 상세·잔액 조회 요청을 처리합니다.
     */
    // GET은 정보를 조회하는 HTTP 요청 방식이다.
    // 최종 주소: GET /api/core/accounts/1 → 내부 ID가 1인 계좌 상세·잔액 조회.
    // 1은 계좌번호(account_number)가 아니라 DB 내부 식별자(account_id)다.
    @GetMapping("/{id}")
    // public: 공개 메서드 / getAccount: Java 메서드 이름 / CoreAccountResponse: 성공 시 반환할 계좌 정보 타입.
    // @PathVariable("id"): 주소의 {id}를 String id에 담는다. /1이면 문자열 "1"이 들어온다.
    // HttpServletRequest: 요청 정보 객체. 여기서는 인증된 사용자와 권한을 확인하는 데 사용한다.
    public CoreAccountResponse getAccount(@PathVariable("id") String id, HttpServletRequest request) {
        // 헤더에 토큰이나 역할 문자열이 있다고 신뢰하면 안 된다.
        // 로그인 모듈이 검증한 사용자와 역할을 Servlet 인증 컨텍스트에 연결해야 한다.
        // 현재 로그인 모듈은 미구현이므로 실제 익명 요청은 401로 차단된다.
        // 1. getUserPrincipal()은 인증된 사용자를 가져온다. null이면 인증된 사용자가 없다는 뜻이다.
        // 이 코드는 직접 로그인하거나 토큰을 검증하는 코드가 아니라, 앞에서 인증됐는지 확인하는 코드다.
        if (request.getUserPrincipal() == null) {
            // throw: 즉시 처리를 중단한다. 계좌 조회까지 진행하지 않는다.
            // CoreAccountQueryExceptionHandler가 이 예외를 HTTP 401과 JSON 오류 응답으로 바꾼다.
            throw new CoreAccountQueryException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        // 2. 인증된 사용자라도 BANK_OPERATOR(은행 운영자) 역할이 있어야 한다.
        // !는 반대라는 뜻이다. 즉, 운영자 역할이 없으면 아래에서 403(권한 없음)을 발생시킨다.
        if (!request.isUserInRole("BANK_OPERATOR")) {
            throw new CoreAccountQueryException(HttpStatus.FORBIDDEN, "FORBIDDEN", "은행 운영자 권한이 필요합니다.");
        }
        // 3. 인증·권한을 통과하면 ID를 서비스로 전달한다. 서비스 → Repository → DB 순서로 조회한다.
        // return: 조회 결과를 반환한다. 성공하면 Spring이 HTTP 200의 JSON 응답으로 보낸다.
        // 서비스에서 ID 형식 오류나 계좌 없음 예외가 발생하면 각각 400·404로 처리된다.
        return service.getAccount(id);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 인증된 은행 운영자에게 계좌 목록(계좌번호 가림)과 종류별 잔액 합계를 돌려줍니다.
     */
    @GetMapping
    public CoreAccountListResponse getAccounts(
            @RequestParam(name = "owner_type", required = false) String ownerType,
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size,
            HttpServletRequest request) {
        if (request.getUserPrincipal() == null) {
            throw new CoreAccountQueryException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
        }
        if (!request.isUserInRole("BANK_OPERATOR")) {
            throw new CoreAccountQueryException(HttpStatus.FORBIDDEN, "FORBIDDEN", "은행 운영자 권한이 필요합니다.");
        }
        return service.getAccounts(ownerType, page, size);
    }
}
