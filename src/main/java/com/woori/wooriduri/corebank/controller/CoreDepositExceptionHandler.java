/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 입금 API의 입력·업무·DB 오류를 명세의 JSON 오류로 변환합니다.
 */
package com.woori.wooriduri.corebank.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import com.woori.wooriduri.corebank.dto.CoreErrorResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;

// 다른 팀의 컨트롤러나 기존 계좌 조회 오류 처리에는 영향을 주지 않는다.
@RestControllerAdvice(assignableTypes = CoreDepositController.class)
public class CoreDepositExceptionHandler {
    @ExceptionHandler(CoreDepositException.class)
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 입금 업무 오류를 지정된 HTTP 상태와 JSON 안내로 변환합니다.
     */
    public ResponseEntity<CoreErrorResponse> business(CoreDepositException exception) {
        // 서비스가 정한 상태·코드·안내문만 반환한다. 요청 전체나 토큰을 출력하지 않는다.
        return ResponseEntity.status(exception.status()).body(new CoreErrorResponse(exception.code(), exception.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 잘못된 JSON과 명세에 없는 입력을 400 응답으로 변환합니다.
     */
    public ResponseEntity<CoreErrorResponse> malformed(HttpMessageNotReadableException exception) {
        // JSON 문법 오류, 알 수 없는 필드 등은 내부 예외 내용을 노출하지 않고 400으로 처리한다.
        return ResponseEntity.badRequest().body(new CoreErrorResponse("INVALID_REQUEST", "입금 JSON 형식과 필드를 확인해주세요."));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 트랜잭션 실패의 내부 DB 정보를 숨기고 500 재시도 안내를 반환합니다.
     */
    public ResponseEntity<CoreErrorResponse> database(RuntimeException exception) {
        // 연결 끊김·교착·시간 초과 등이면 트랜잭션이 취소된다. 새 키로 무작정 재요청하지 않는다.
        // 클라이언트는 기존 은행 거래번호로 결과를 확인하고 같은 키·본문으로 재시도해야 한다.
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(new CoreErrorResponse("INTERNAL_ERROR", "입금 처리 결과를 기존 거래번호로 확인한 후 같은 요청 키로 재시도해주세요."));
    }
}
