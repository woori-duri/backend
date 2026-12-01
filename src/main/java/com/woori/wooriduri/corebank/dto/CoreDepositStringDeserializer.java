/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 입금 JSON의 숫자·불리언을 문자열로 자동 변환하지 않고 명세의 문자열 타입만 허용합니다.
 */
package com.woori.wooriduri.corebank.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

// 기본 JSON 변환기는 숫자 100을 문자열 "100"으로 바꿀 수 있다. 금융 계약에서는 잘못된 타입을 숨기지 않는다.
public class CoreDepositStringDeserializer extends ValueDeserializer<String> {
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: JSON 문자열 토큰만 읽고 다른 타입은 입력 오류로 처리합니다.
     */
    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            // HTTP 변환기가 이 예외를 잘못된 JSON 본문으로 감싸고 입금 오류 처리기가 400으로 응답한다.
            throw new IllegalArgumentException("입금 필드는 JSON 문자열이어야 합니다.");
        }
        return parser.getString();
    }
}
