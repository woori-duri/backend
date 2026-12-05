/**
 * 담당자: 김수아
 * 날짜: 2026-12-03
 * 기능: 계약서 AI 대조 오류를 안전한 HTTP 메시지로 반환합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: DB 오류를 원인으로 품은 업무 거절(ResponseStatusException)이 503 "계약서 DB 작업 실패"로 바뀌지 않고 정한 상태·문구 그대로 응답되도록 처리기를 추가했습니다.
 */
package com.woori.wooriduri.regist.controller;

import com.woori.wooriduri.regist.exception.GenerationException;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = PlatformRegistrationController.class)
public class ContractReviewErrorHandler {
    @ExceptionHandler(GenerationException.class)
    public ResponseEntity<Map<String, String>> generation(GenerationException error) {
        return ResponseEntity.status(error.getStatus()).body(Map.of("code", error.getCode(), "message", error.getMessage()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 400·409 같은 업무 거절을 정한 상태 코드와 한국어 안내 문구로 응답합니다.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> status(ResponseStatusException error) {
        var status = org.springframework.http.HttpStatus.resolve(error.getStatusCode().value());
        String message = error.getReason() == null ? "요청을 처리할 수 없습니다." : error.getReason();
        return ResponseEntity.status(error.getStatusCode())
                .body(Map.of("code", status == null ? "REQUEST_REJECTED" : status.name(), "message", message));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, String>> database(DataAccessException error) {
        return ResponseEntity.status(503).body(Map.of("code", "DATABASE_UNAVAILABLE", "message", "계약서 DB 작업에 실패했습니다."));
    }
}
