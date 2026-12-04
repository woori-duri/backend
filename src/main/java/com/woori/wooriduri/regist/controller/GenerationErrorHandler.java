/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿 생성 오류를 비밀정보가 없는 HTTP 응답으로 변환합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.woori.wooriduri.regist.exception.GenerationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Map;

@RestControllerAdvice(assignableTypes = IndustryTemplateController.class)
public class GenerationErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(GenerationErrorHandler.class);

    @ExceptionHandler(GenerationException.class)
    public ResponseEntity<Map<String, String>> generation(GenerationException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "message", e.getMessage()));
    }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<Map<String, String>> request(Exception e) {
        return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST", "message", "업종명을 포함한 올바른 JSON을 입력해주세요."));
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> conflict(Exception e) {
        return ResponseEntity.status(409).body(Map.of("code", "TEMPLATE_SAVE_CONFLICT", "message", "저장 제약조건 충돌입니다. 새 요청으로 재시도해주세요."));
    }
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, String>> database(Exception e) {
        return ResponseEntity.status(503).body(Map.of("code", "DATABASE_UNAVAILABLE", "message", "DB 작업에 실패했습니다."));
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> unexpected(Exception e) {
        log.error("Unexpected error while generating industry template draft", e);
        return ResponseEntity.internalServerError().body(Map.of("code", "GENERATION_FAILED", "message", "초안 생성 처리에 실패했습니다."));
    }
}
