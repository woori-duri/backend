/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험에서 고를 수 있는 업종(항공·의약품)과 업종별 은행 승인 정산 규칙(수수료율·정산 시작 조건·지급 주기)을 담습니다.
 */
package com.woori.wooriduri.regist.dto;

import java.util.List;

public record TrialRuleResponse(List<Industry> industries) {
    public record Industry(String code, String name, List<Rule> rules) {}

    /** feeRate는 퍼센트 문자열(예: "7.0"), dayBasis는 BUSINESS_DAY·CALENDAR_DAY, payoutTime은 HH:mm. */
    public record Rule(long templateId, String version, String feeRate, int feeBps, String event, String eventLabel,
                       int confirmDays, int payoutDays, String dayBasis, String payoutTime) {}
}
