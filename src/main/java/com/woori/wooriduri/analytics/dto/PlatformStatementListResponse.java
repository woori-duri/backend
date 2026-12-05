/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 플랫폼 운영자의 정산 명세 화면에 업무일별 지급 명세(매출·PG 수수료·플랫폼 수수료·입점사 판매대금)와 입점사별 내역을 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;
import java.util.List;

public record PlatformStatementListResponse(String platformName, List<Statement> statements, String refreshedAt) {
    /** 금액은 모두 원 단위 문자열. serviceFrom~serviceTo는 이 명세에 들어간 건의 서비스 이용 완료일 범위입니다. */
    public record Statement(LocalDate date, String paidAt, long count, String baseAmount, String discountAmount,
                            String pgFeeAmount, String platformFeeAmount, String sellerAmount, String platformPayoutAmount,
                            LocalDate serviceFrom, LocalDate serviceTo, List<MerchantLine> merchants) {}
    public record MerchantLine(long merchantId, String name, long count, String baseAmount, String platformFeeAmount,
                               String sellerAmount) {}
}
