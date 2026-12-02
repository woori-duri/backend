/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 대외계 마감 수집의 기준 시각, 단계별 결과와 정산 가능 PG 배치 수를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDateTime;
import java.util.List;

/** asOf는 한국 시간 기준이다. readyBatches는 수집 후 정산계가 대사를 시작할 수 있는 배치 수(조회 실패 시 null). */
public record ExternalCollectResponse(LocalDateTime asOf, List<CollectStepResponse> steps, Integer readyBatches) {}
