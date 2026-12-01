/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 계좌 조회 HTTP 요청과 오류 응답을 처리합니다.
 */
package com.woori.wooriduri.corebank.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import com.woori.wooriduri.corebank.dto.CoreErrorResponse;
import com.woori.wooriduri.corebank.service.CoreAccountQueryException;

// 이 컨트롤러에만 적용하여 다른 팀원의 오류 처리 규칙에 영향을 주지 않는다.
@RestControllerAdvice(assignableTypes = CoreAccountQueryController.class)
public class CoreAccountQueryExceptionHandler {
    // 지정한 예외가 컨트롤러 처리 중 발생하면 Spring이 이 메서드로 전달한다.
    @ExceptionHandler(CoreAccountQueryException.class)
    public ResponseEntity<CoreErrorResponse> handleQuery(CoreAccountQueryException exception) {
        // ResponseEntity는 HTTP 상태와 응답 본문을 함께 지정하는 객체다.
        // status()로 상태 코드를 정하고 body()로 명세의 code/message JSON 본문을 지정한다.
        return ResponseEntity.status(exception.status())
            .body(new CoreErrorResponse(exception.code(), exception.getMessage()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: DB 조회 실패를 내부 접속 정보 없이 명세의 서버 오류로 변환합니다.
     */
    // JdbcTemplate의 DB 접근 오류를 여기서 처리한다. SQL·DB 비밀번호 등 내부 정보는 반환하지 않는다.
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<CoreErrorResponse> handleDatabaseFailure(DataAccessException exception) {
        // 연결 실패를 '계좌 없음'으로 바꾸면 안 된다. 조회 실패는 별도 500 오류다.
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(new CoreErrorResponse("INTERNAL_ERROR", "계좌 조회 중 오류가 발생했습니다."));
    }
}
