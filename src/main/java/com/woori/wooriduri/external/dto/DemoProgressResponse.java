/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 정산 운영 화면이 완료 표시·다음에 켤 버튼과 다른 담당자가 실행 중인 단계를 알 수 있도록 날짜별 진행 상태를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 시작일을 정하기 전에는 startDate, nextDate, nextStep이 null이다. 실행 중인 작업이 없으면 running이 null이다. */
public record DemoProgressResponse(boolean enabled, LocalDate startDate, LocalDate nextDate, String nextStep,
                                   List<Completed> completed, Running running) {
    public record Completed(LocalDate date, String step) {}

    /** step은 START(시작 준비) 또는 PG_CLOSE·COLLECT·SETTLE·PAYOUT이다. startedAt은 UTC 시각이다. */
    public record Running(LocalDate date, String step, Instant startedAt) {}
}
