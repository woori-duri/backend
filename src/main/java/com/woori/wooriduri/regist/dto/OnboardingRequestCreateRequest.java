/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험 화면에서 예비 플랫폼이 남기는 도입 신청(회사·담당자 연락처·고른 규칙·월 예상 주문 수·문의 내용·체험 결과 요약)을 담습니다.
 */
package com.woori.wooriduri.regist.dto;

public record OnboardingRequestCreateRequest(String companyName, String contactName, String contactEmail,
                                             String contactPhone, Long templateId, Integer monthlyOrderCount,
                                             String message, TrialSnapshot trial) {
    /** 체험 결과 요약. 숫자만 받아 서버가 정해진 모양으로 저장합니다. */
    public record TrialSnapshot(String source, Integer weeks, Long orderCount, Long orderAmount, Long sellerAmount,
                                Long platformFee) {}
}
