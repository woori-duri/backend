/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 계좌 상세·목록 조회 규칙과 오류를 처리합니다.
 */
package com.woori.wooriduri.corebank.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import com.woori.wooriduri.corebank.dto.CoreAccountListResponse;
import com.woori.wooriduri.corebank.dto.CoreAccountResponse;
import com.woori.wooriduri.corebank.repository.CoreAccountQueryRepository;

// Spring이 업무 처리를 담당하는 객체로 등록한다. 컨트롤러가 이 서비스를 주입받아 사용한다.
@Service
public class CoreAccountQueryService {
    // DB 접근 담당 객체다. 서비스는 SQL 대신 Repository의 조회 메서드를 호출한다.
    // final은 생성자에서 정한 참조를 나중에 바꾸지 못하게 한다.
    private final CoreAccountQueryRepository repository;

    // Spring이 Repository 객체를 전달한다. this.repository는 이 클래스의 필드를 가리킨다.
    public CoreAccountQueryService(CoreAccountQueryRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 명세의 숫자 문자열 ID를 검증하고 계좌 조회 결과 또는 대상 없음 오류를 반환합니다.
     */
    // String id: 컨트롤러에서 받은 내부 계좌 ID(예: "1").
    // CoreAccountResponse: 조회 성공 시 반환할 계좌 정보의 타입이다.
    public CoreAccountResponse getAccount(String id) {
        // OpenAPI는 숫자 문자열을 허용한다. DB의 signed BIGINT 범위를 넘는 값은 400으로 처리한다.
        // 1. null은 값 없음, ||는 또는, !는 반대라는 뜻이다.
        // matches("[0-9]+")는 전체 문자열이 한 자리 이상의 숫자로만 구성됐는지 검사한다.
        // 따라서 null, "abc", "-1", "1.2"는 아래에서 오류로 처리한다.
        if (id == null || !id.matches("[0-9]+")) {
            // 오류 객체를 만들어 던진다. 이 시점에서 처리가 중단되므로 DB 조회는 실행하지 않는다.
            throw invalidId();
        }
        // 2. DB의 BIGINT와 대응하는 Java 정수 타입 long으로 변환할 준비를 한다.
        // final 지역 변수는 값을 한 번 정하면 다시 대입할 수 없다.
        final long accountId;
        // try는 변환을 시도하고, catch는 변환 중 발생한 지정 예외를 처리한다.
        try {
            // 예: 문자열 "1" → 정수 1. 숫자 문자열이어도 long의 최댓값을 넘으면 변환에 실패한다.
            accountId = Long.parseLong(id);
        } catch (NumberFormatException exception) {
            // 범위를 벗어난 ID는 서버 장애(500)가 아니라 잘못된 요청(400)으로 안내한다.
            // 오류 객체를 만들어 던진다. 이 시점에서 처리가 중단되므로 DB 조회는 실행하지 않는다.
            throw invalidId();
        }
        // 단일 SELECT로 잔액과 예약액을 함께 읽는다. 조회는 잔액·원장을 변경하지 않는다.
        // 3. findById는 Optional을 반환한다. Optional은 조회 결과가 있거나 없음을 표현하는 상자다.
        // orElseThrow: 결과가 있으면 꺼내 반환하고, 없으면 아래에서 만든 예외를 던진다.
        // () -> 는 결과가 없을 때 실행할 예외 생성 코드를 전달하는 람다 표현식이다.
        return repository.findById(accountId).orElseThrow(() ->
            new CoreAccountQueryException(HttpStatus.NOT_FOUND, "NOT_FOUND", "계좌가 존재하지 않습니다."));
    }

    // private: 이 클래스 내부에서만 사용하는 보조 메서드다.
    // 같은 입력 오류를 여러 곳에서 일관되게 만들기 위해 분리했다. 여기서는 예외를 만들기만 한다.
    // 호출한 쪽의 throw가 실제 처리를 중단하며, 오류 처리기가 HTTP 400과 JSON 응답으로 변환한다.
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 계좌 종류·페이지 값을 검사한 뒤 계좌 목록과 종류별 잔액 합계를 돌려줍니다.
     */
    public CoreAccountListResponse getAccounts(String ownerType, String page, String size) {
        String type = ownerType == null || ownerType.isBlank() ? null : ownerType.trim();
        if (type != null && !type.matches("[A-Z_]{1,20}")) {
            throw new CoreAccountQueryException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "계좌 종류를 확인해 주세요.");
        }
        int pageNo = number(page, 0, 0, 100000);
        int pageSize = number(size, 20, 1, 100);
        return repository.findPage(type, pageNo, pageSize);
    }

    private static int number(String value, int fallback, int min, int max) {
        if (value == null || value.isBlank()) return fallback;
        if (!value.matches("[0-9]{1,6}") || Integer.parseInt(value) < min || Integer.parseInt(value) > max) {
            throw new CoreAccountQueryException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                "page는 0~100000, size는 1~100 사이의 숫자여야 합니다.");
        }
        return Integer.parseInt(value);
    }

    private CoreAccountQueryException invalidId() {
        return new CoreAccountQueryException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
            "계좌 ID는 BIGINT 범위의 음수가 아닌 숫자 문자열이어야 합니다.");
    }
}
