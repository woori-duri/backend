/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 운영자의 입점사 관리 화면에 로그인한 플랫폼 소속 입점사의 계좌 확인 여부, 승인 계약 조건, 정산 현황을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.util.List;

/** 계좌번호는 담지 않습니다(은행명과 확인 여부만). */
public record PlatformMerchantListResponse(String platformName, List<Row> merchants, String refreshedAt) {
    public record Row(long merchantId, String code, String name, String status,
                      String bankName, boolean accountVerified, String accountStatus,
                      String contractVersion, String contractStatus, String feeRate, String payoutRule,
                      long paidCount, String paidAmount, long dueCount, String dueAmount, String nextDate,
                      long waitingUsage, long held) {}
}
