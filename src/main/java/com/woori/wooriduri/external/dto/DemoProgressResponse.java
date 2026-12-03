/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 시연 화면이 완료 표시와 다음에 켤 버튼을 정할 수 있도록 날짜별 진행 상태를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;
import java.util.List;

/** 시작 상태를 저장하기 전에는 startDate, nextDate, nextStep이 null이다. */
public record DemoProgressResponse(boolean enabled, LocalDate startDate, LocalDate nextDate, String nextStep,
                                   List<Completed> completed) {
    public record Completed(LocalDate date, String step) {}
}
