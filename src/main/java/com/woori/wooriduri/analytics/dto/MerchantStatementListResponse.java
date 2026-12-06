/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자의 정산 명세서 화면에 지급일별 명세(매출·할인·PG 수수료·플랫폼 수수료·판매대금)를 담습니다.
 */
package com.woori.wooriduri.analytics.dto;

import java.time.LocalDate;
import java.util.List;

public record MerchantStatementListResponse(String merchantName, String platformName, List<Statement> statements,
                                            String refreshedAt) {
    /** 금액은 원 단위 문자열. serviceFrom~serviceTo는 이 명세에 들어간 건의 서비스 이용 완료일 범위입니다. */
    public record Statement(LocalDate date, String paidAt, long count, String baseAmount, String discountAmount,
                            String pgFeeAmount, String platformFeeAmount, String sellerAmount,
                            LocalDate serviceFrom, LocalDate serviceTo) {}
}
