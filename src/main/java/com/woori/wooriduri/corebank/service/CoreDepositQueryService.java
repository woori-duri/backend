/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 입금 조회 규칙과 오류를 처리합니다.
 */
package com.woori.wooriduri.corebank.service;

import com.woori.wooriduri.corebank.dto.CoreDepositAllocationResponse;
import com.woori.wooriduri.corebank.repository.CoreDepositAllocationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;
import com.woori.wooriduri.corebank.repository.CoreDepositQueryRepository;

// Spring이 업무 처리를 담당하는 객체로 등록한다. 컨트롤러가 이 서비스를 주입받아 사용한다.
@Service
public class CoreDepositQueryService {
    // DB 접근 담당 객체다. 서비스는 SQL 대신 Repository의 조회 메서드를 호출한다.
    // final은 생성자에서 정한 참조를 나중에 바꾸지 못하게 한다.
    private final CoreDepositQueryRepository repository;
    private final CoreDepositAllocationRepository allocations;

    // Spring이 Repository 객체를 전달한다. this.repository는 이 클래스의 필드를 가리킨다.
    public CoreDepositQueryService(CoreDepositQueryRepository repository, CoreDepositAllocationRepository allocations) {
        this.repository = repository;
        this.allocations = allocations;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 명세의 숫자 문자열 ID를 검증하고 입금 조회 결과 또는 대상 없음 오류를 반환합니다.
     */
    // String id: 컨트롤러에서 받은 내부 입금 ID(예: "1").
    // CoreDepositResponse: 조회 성공 시 반환할 입금 정보의 타입이다.
    public CoreDepositResponse getDeposit(String id) {
        long depositId = parseDepositId(id);
        // 단일 SELECT로 입금액·예약액·처리 상태를 함께 읽는다. 조회는 잔액·원장을 변경하지 않는다.
        // 3. findById는 Optional을 반환한다. Optional은 조회 결과가 있거나 없음을 표현하는 상자다.
        // orElseThrow: 결과가 있으면 꺼내 반환하고, 없으면 아래에서 만든 예외를 던진다.
        // () -> 는 결과가 없을 때 실행할 예외 생성 코드를 전달하는 람다 표현식이다.
        return repository.findById(depositId).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "입금이 존재하지 않습니다."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 ID를 확인하고 저장된 결제별 귀속 내역을 반환합니다.
     */
    public CoreDepositAllocationResponse getAllocations(String id) {
        long depositId = parseDepositId(id);
        return allocations.findByDepositId(depositId).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "입금이 존재하지 않습니다."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 주소에서 받은 숫자 문자열을 DB 조회용 입금 ID로 바꿉니다.
     */
    private long parseDepositId(String id) {
        // OpenAPI는 숫자 문자열을 허용한다. DB의 signed BIGINT 범위를 넘는 값은 400으로 처리한다.
        // 1. null은 값 없음, ||는 또는, !는 반대라는 뜻이다.
        // matches("[0-9]+")는 전체 문자열이 한 자리 이상의 숫자로만 구성됐는지 검사한다.
        // 따라서 null, "abc", "-1", "1.2"는 아래에서 오류로 처리한다.
        if (id == null || !id.matches("[0-9]+")) {
            // 오류 객체를 만들어 던진다. 이 시점에서 처리가 중단되므로 DB 조회는 실행하지 않는다.
            throw invalidId();
        }
        // 2. DB의 BIGINT와 대응하는 Java 정수 타입 long으로 변환할 준비를 한다.
        // try는 변환을 시도하고, catch는 변환 중 발생한 지정 예외를 처리한다.
        try {
            // 예: 문자열 "1" → 정수 1. 숫자 문자열이어도 long의 최댓값을 넘으면 변환에 실패한다.
            return Long.parseLong(id);
        } catch (NumberFormatException exception) {
            // 범위를 벗어난 ID는 서버 장애(500)가 아니라 잘못된 요청(400)으로 안내한다.
            // 오류 객체를 만들어 던진다. 이 시점에서 처리가 중단되므로 DB 조회는 실행하지 않는다.
            throw invalidId();
        }
    }

    // private: 이 클래스 내부에서만 사용하는 보조 메서드다.
    // 같은 입력 오류를 여러 곳에서 일관되게 만들기 위해 분리했다. 여기서는 예외를 만들기만 한다.
    // 호출한 쪽의 throw가 실제 처리를 중단하며, 오류 처리기가 HTTP 400과 JSON 응답으로 변환한다.
    private CoreDepositException invalidId() {
        return new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
            "입금 ID는 BIGINT 범위의 음수가 아닌 숫자 문자열이어야 합니다.");
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 거래번호를 검사하고 현재 어댑터에 연결된 입금을 반환합니다.
     */
    public CoreDepositResponse getByReference(String reference, String actor) {
        // 입금 저장 시 사용하는 거래번호 길이와 동일한 범위만 허용한다.
        if (reference == null || reference.isBlank() || reference.length() > 100) {
            throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "은행 거래번호는 1~100자로 입력해주세요.");
        }
        // 다른 사용자의 거래인지, 거래 자체가 없는지 구별할 수 없도록 같은 응답을 준다.
        return repository.findByReference(reference, CoreDepositService.actorHash(actor)).orElseThrow(() ->
            new CoreDepositException(HttpStatus.NOT_FOUND, "NOT_FOUND", "조회 가능한 입금이 없습니다."));
    }
}
