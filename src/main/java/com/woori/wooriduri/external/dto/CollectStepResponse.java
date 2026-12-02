/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 대외계 마감 수집 한 단계의 이름, 성공 여부, 처리 건수와 짧은 설명을 담습니다.
 */
package com.woori.wooriduri.external.dto;

/** status는 OK 또는 FAILED. count는 건수를 알 수 없는 단계에서 null이다. 실패 사유에는 내부 오류 내용을 넣지 않는다. */
public record CollectStepResponse(String step, String status, Long count, String detail) {

    public static CollectStepResponse ok(String step, Long count, String detail) {
        return new CollectStepResponse(step, "OK", count, detail);
    }

    public static CollectStepResponse failed(String step) {
        return new CollectStepResponse(step, "FAILED", null, "처리 중 오류가 발생했습니다. 다음 실행에서 다시 시도합니다.");
    }
}
