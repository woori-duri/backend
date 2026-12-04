/**
 * 담당자: 김수아
 * 날짜: 2026-12-03
 * 기능: 계약서 AI 대조 오류를 안전한 HTTP 메시지로 반환합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.woori.wooriduri.regist.exception.GenerationException;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = PlatformRegistrationController.class)
public class ContractReviewErrorHandler {
    @ExceptionHandler(GenerationException.class)
    public ResponseEntity<Map<String, String>> generation(GenerationException error) {
        return ResponseEntity.status(error.getStatus()).body(Map.of("code", error.getCode(), "message", error.getMessage()));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, String>> database(DataAccessException error) {
        return ResponseEntity.status(503).body(Map.of("code", "DATABASE_UNAVAILABLE", "message", "계약서 DB 작업에 실패했습니다."));
    }
}
