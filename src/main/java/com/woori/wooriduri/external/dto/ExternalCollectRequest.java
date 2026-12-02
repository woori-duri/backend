/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 시연 화면의 대외계 수집 버튼이 수집 기준 시각(KST)을 전달합니다.
 */
package com.woori.wooriduri.external.dto;

import java.time.LocalDateTime;

/** asOf: 이 시각에 수집한 것처럼 실행한다. 이 시각보다 미래인 원천 거래는 수집하지 않는다. 없으면 현재 시각. */
public record ExternalCollectRequest(LocalDateTime asOf) {}
