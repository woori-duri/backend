/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 지급·반환 API 오류의 상태 코드와 안내 문구를 정합니다.
 */
package com.woori.wooriduri.corebank.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import com.woori.wooriduri.corebank.dto.CoreErrorResponse;
import com.woori.wooriduri.corebank.service.CoreDepositException;

@RestControllerAdvice(assignableTypes = {CoreTransferController.class, CoreRefundController.class})
public class CoreTransferExceptionHandler {
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 조건을 충족하지 못한 이유를 요청자에게 안내합니다.
     */
    @ExceptionHandler(CoreDepositException.class)
    public ResponseEntity<CoreErrorResponse> business(CoreDepositException exception) {
        return ResponseEntity.status(exception.status()).body(new CoreErrorResponse(exception.code(), exception.getMessage()));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 형식이나 필드가 잘못된 지급 요청을 400으로 변환합니다.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CoreErrorResponse> malformed() {
        return ResponseEntity.badRequest().body(new CoreErrorResponse("INVALID_REQUEST", "요청 JSON과 지시 ID를 확인해주세요."));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: DB 내부 오류를 숨기고 기존 지급 지시로 상태를 확인하도록 안내합니다.
     */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<CoreErrorResponse> database() {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(new CoreErrorResponse("INTERNAL_ERROR", "기존 지시 ID로 처리 상태를 확인해주세요."));
    }
}
