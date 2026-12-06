/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자의 지급 계좌 화면에 등록 계좌(은행·예금주·확인 상태), 계약 조건, 이 계좌로 받은 금액을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;

/** 계좌번호는 보안을 위해 담지 않습니다. receivedAmount는 원 단위 문자열입니다. */
public record MerchantAccountResponse(String merchantName, String merchantCode, String platformName,
                                      String merchantStatus, String bankName, String accountHolder,
                                      boolean accountVerified, String accountStatus, String contractVersion,
                                      String feeRate, String payoutRule, long receivedCount, String receivedAmount,
                                      LocalDate lastPaidDate, long dueCount, String dueAmount, LocalDate nextDate,
                                      String refreshedAt) {}
