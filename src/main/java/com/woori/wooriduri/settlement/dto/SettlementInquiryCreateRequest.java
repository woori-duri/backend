/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자·플랫폼 운영자가 정산 문의를 남길 때 보내는 문의 유형, 대상 정산 건(선택), 내용을 담습니다.
 */
package com.woori.wooriduri.settlement.dto;

/** type: AMOUNT(금액 산식 확인) · DELAY(지급 지연) · DISPUTE(이의제기) · ACCOUNT(지급 계좌) · SUPPLEMENT(자료 보완, 플랫폼만) · OTHER(기타). itemId는 없어도 됩니다. */
public record SettlementInquiryCreateRequest(String type, Long itemId, String content) {}
