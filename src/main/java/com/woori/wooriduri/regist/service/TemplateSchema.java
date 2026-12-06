/**
 * 담당자: 김수아
 * 날짜: 2026-11-29
 * 기능: 업종 초안의 JSON 스키마에 허용 이벤트와 미확정 이벤트를 반영합니다.
 */
package com.woori.wooriduri.regist.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.List;
import java.io.IOException;

@Component
public class TemplateSchema {
    private final JsonNode schema;
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: 등록 기능 내부의 클래스패스 리소스에서 JSON 스키마를 읽습니다.
     */
    public TemplateSchema(ObjectMapper mapper) {
        try (var in = new ClassPathResource("regist/ai/template-schema.json").getInputStream()) {
            schema = mapper.readTree(in);
        } catch (IOException e) { throw new IllegalStateException("AI JSON schema missing", e); }
    }
    public JsonNode get() { return schema.deepCopy(); }
    private void normalizeClaudeSchema(JsonNode node) {
        if (node.isObject()) {
            var object = (ObjectNode) node;
            if (object.path("type").isString()
                    && object.path("type").asText().equals("object")
                    && object.path("properties").isObject()) {
                var required = object.putArray("required");
                object.path("properties").properties().forEach(entry -> required.add(entry.getKey()));
                object.put("additionalProperties", false);
            }
            for (var entry : object.properties()) normalizeClaudeSchema(entry.getValue());
        } else if (node.isArray()) {
            for (var item : node) normalizeClaudeSchema(item);
        }
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-29
     * 기능: 업종별 플랫폼 이벤트와 PG 이벤트 및 미확정 null을 응답 스키마에 반영합니다.
     */
    public JsonNode forEvents(List<String> platformEvents) {
        var result = get();
        var event = (ObjectNode) result.get("properties").get("confirm_rule")
                .get("properties").get("event").get("anyOf").get(0);
        var allowed = new LinkedHashSet<>(platformEvents);
        allowed.add("PAYMENT_APPROVED");
        var values = event.putArray("enum");
        allowed.forEach(values::add);
        normalizeClaudeSchema(result);
        return result;
    }
}
