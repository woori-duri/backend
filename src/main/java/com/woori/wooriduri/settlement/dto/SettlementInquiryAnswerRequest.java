/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 정산 담당이 문의 처리 상태를 바꾸거나 답변을 남길 때 보내는 상태와 답변 내용을 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

/** status: IN_REVIEW(확인 중) · ANSWERED(답변 완료, answer 필수) · CLOSED(종료). */
public record SettlementInquiryAnswerRequest(String status, String answer) {}
