/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 검증된 AI 등록 템플릿의 응답 구조를 정의합니다.
 */
package com.woori.wooriduri.regist.dto;

import tools.jackson.databind.JsonNode;

/** JSON columns retain the agreed snake_case contract and are checked against template-schema.json. */
public record AiTemplateResponse(JsonNode recipients, JsonNode fee_policy, JsonNode confirm_rule,
        JsonNode settlement_cycle, JsonNode refund_policy, JsonNode custom_fields, JsonNode law_refs) { }
