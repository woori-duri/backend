/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 고른 업무일의 지급 처리 구간(UTC 시작·끝)과 그 구간을 정한 방식을 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDate;

/**
 * source가 PAYOUT_RUN이면 그날 ④ 지급을 실행한 구간, RUNNING이면 ③ 정산 완료부터 지금까지(④ 지급 전·진행 중), CALENDAR_DAY면 자동 처리용 한국 날짜 하루, NOT_RUN이면 아직 지급 전이라
 * 구간이 없다. from·to는 ISO UTC 시각 문자열이다.
 */
public record DemoPayoutWindowResponse(LocalDate date, String source, String from, String to) {}
