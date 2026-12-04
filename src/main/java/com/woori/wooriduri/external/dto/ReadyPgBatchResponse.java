/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 정산계에 전달하는 대사 준비 완료 PG 배치의 명세 신고값과 계정계 입금 정보를 담습니다.
 */
package com.woori.wooriduri.external.dto;

import java.math.BigDecimal;

/**
 * 명세 신고액(declaredAmount)과 실제 입금액(depositAmount)은 같다고 가정하지 않고 둘 다 전달한다.
 * 금액 일치 판단은 정산계의 대사가 맡는다.
 */
public record ReadyPgBatchResponse(
    long batchRecordId,
    String pgId,
    String batchId,
    String platformCode,
    String mid,
    int declaredCount,
    BigDecimal declaredAmount,
    long depositId,
    BigDecimal depositAmount
) {}
