/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 등록 담당이 도입 신청을 연락함·종료로 바꿀 때 보내는 상태를 담습니다.
 */
package com.woori.wooriduri.regist.dto;

/** status: CONTACTED · CLOSED. */
public record OnboardingStatusRequest(String status) {}
