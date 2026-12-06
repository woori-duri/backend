/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: Claude API에 업종 초안과 계약서 대조 요청을 보내고 응답 오류를 처리합니다.
 */
package com.woori.wooriduri.regist.client;

import com.woori.wooriduri.regist.config.ClaudeProperties;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.service.PromptBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;

@Component
public class ClaudeClient {
    private static final Logger log = LoggerFactory.getLogger(ClaudeClient.class);
    private final RestClient client;
    private final ClaudeProperties properties;
    private final ObjectMapper mapper;
    public ClaudeClient(@Qualifier("claudeRestClient") RestClient client,
                        ClaudeProperties properties, ObjectMapper mapper) {
        this.client = client; this.properties = properties; this.mapper = mapper;
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: Claude에 여섯 항목의 간결한 JSON 초안을 요청합니다.
     */
    public String generate(String prompt, JsonNode schema) {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            throw new GenerationException("CLAUDE_NOT_CONFIGURED", HttpStatus.SERVICE_UNAVAILABLE,
                    "ANTHROPIC_API_KEY 설정이 필요합니다.");
        }
        try {
            var userInput = mapper.createObjectNode();
            try {
                userInput.set("industry_context", mapper.readTree(prompt));
            } catch (RuntimeException malformedContext) {
                userInput.put("industry_context", prompt);
            }
            userInput.set("required_sections", mapper.createArrayNode().add("recipients")
                    .add("fee_policy").add("confirm_rule").add("settlement_cycle")
                    .add("refund_policy").add("custom_fields"));
            userInput.put("output_format", PromptBuilder.OUTPUT_FORMAT);
            String userMessage = mapper.writeValueAsString(userInput);
            var body = Map.of("model", properties.getModel(), "max_tokens", properties.getMaxOutputTokens(),
                    "system", PromptBuilder.INSTRUCTIONS,
                    "messages", List.of(Map.of("role", "user", "content", userMessage)));
            return client.post().uri("/v1/messages")
                    .header("x-api-key", properties.getApiKey())
                    .header("anthropic-version", "2026-10-21")
                    .contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status != 200) {
                            byte[] errorBytes = response.getBody().readNBytes(8192);
                            String detail = safeErrorDetail(errorBytes);
                            throw upstream(status, detail);
                        }
                        byte[] bytes = response.getBody().readNBytes(properties.getMaxResponseBytes() + 1);
                        if (bytes.length == 0 || bytes.length > properties.getMaxResponseBytes())
                            throw GenerationException.invalid();
                        return extract(mapper.readTree(bytes));
                    });
        } catch (GenerationException e) { throw e;
        } catch (ResourceAccessException e) {
            Throwable cause = e.getMostSpecificCause();
            log.warn("Claude transport failure: {}", cause.getClass().getSimpleName());
            throw new GenerationException("CLAUDE_UNAVAILABLE", HttpStatus.GATEWAY_TIMEOUT,
                    "Claude 연결 또는 응답 시간이 초과되었습니다.");
        } catch (RuntimeException e) {
            throw new GenerationException("CLAUDE_RESPONSE_PARSE_ERROR", HttpStatus.BAD_GATEWAY,
                    "Claude 응답을 처리할 수 없습니다.");
        }
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-03
     * 기능: 계약서 원문과 확정 정책을 여섯 항목별로 대조한 JSON을 요청합니다.
     */
    public String reviewContract(String sourceText, String policyJson) {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank())
            throw new GenerationException("CLAUDE_NOT_CONFIGURED", HttpStatus.SERVICE_UNAVAILABLE,
                    "ANTHROPIC_API_KEY 설정이 필요합니다.");
        if (sourceText.length() + policyJson.length() > properties.getMaxPromptChars())
            throw new GenerationException("CONTRACT_TOO_LONG", HttpStatus.BAD_REQUEST, "계약서 또는 정책 내용이 너무 깁니다.");
        String instructions = "계약서 원문과 정책을 비교한다. 반드시 JSON 객체만 반환한다. " +
                "items 배열은 recipients_text, fee_policy_text, confirm_rule_text, settlement_cycle_text, " +
                "refund_policy_text, hold_policy_text 순서로 정확히 6개다. 각 객체의 키는 field, status, " +
                "reason, suggestion, contract_value, policy_value, evidence다. " +
                "status는 MATCH, MISMATCH, REVIEW 중 하나다. 원문에 없는 값은 추측하지 말고 REVIEW로 둔다. " +
                "수수료율, 지급일수, 영업일 여부, 기산점, 보류율과 조건을 함께 비교한다. " +
                "evidence는 계약서 원문에서 그대로 인용한 짧은 부분이며 없으면 빈 문자열이다. " +
                "reason과 suggestion은 짧은 한국어로 쓴다. 계약서 변경이나 법적 효력은 단정하지 않는다. " +
                // 최종관 2026-12-06: 정책의 영문 코드와 화면 표기(FLIGHT_USED, 항공사 등)를 계약서의 한국어 표현과 의미로 비교하게 해 표기 차이로 인한 오탐을 줄인다.
                "정책의 영문 코드(예: FLIGHT_USED, DELIVERY_ACCEPTED, PLATFORM, BUSINESS)와 업종 표기(예: 항공사, 공급사)는 " +
                "계약서의 한국어 표현과 의미로 비교하고, 같은 업무 사건이나 같은 대상이면 표기가 달라도 MATCH로 본다. " +
                "정책값이 비어 있으면 MISMATCH가 아니라 REVIEW로 둔다. " +
                "취소·환불은 정책 refund_policy의 기간별 공제율(review_groups.rows의 when·rate, rules)을 계약서의 기간별 수수료와, " +
                "deadline_business_days(소비자 환급 기한)를 계약서의 환급 기한과 각각 비교한다. 기간과 비율이 모두 같으면 MATCH다. " +
                "지급보류는 사용 여부와 보류율을 비교하고, 사유·해제 조건 문구는 서로 모순되지 않으면 표현이 달라도 MATCH로 본다.";
        try {
            var body = Map.of("model", properties.getModel(), "max_tokens", properties.getMaxOutputTokens(),
                    "system", instructions,
                    "messages", List.of(Map.of("role", "user", "content", mapper.writeValueAsString(Map.of(
                            "contract_source", sourceText, "policy", mapper.readTree(policyJson))))));
            return client.post().uri("/v1/messages")
                    .header("x-api-key", properties.getApiKey())
                    .header("anthropic-version", "2026-10-21")
                    .contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status != 200) throw upstream(status, safeErrorDetail(response.getBody().readNBytes(8192)));
                        byte[] bytes = response.getBody().readNBytes(properties.getMaxResponseBytes() + 1);
                        if (bytes.length == 0 || bytes.length > properties.getMaxResponseBytes()) throw GenerationException.invalid();
                        return extract(mapper.readTree(bytes));
                    });
        } catch (GenerationException e) { throw e;
        } catch (ResourceAccessException e) {
            log.warn("Claude contract review transport failure: {}", e.getMostSpecificCause().getClass().getSimpleName());
            throw new GenerationException("CLAUDE_UNAVAILABLE", HttpStatus.GATEWAY_TIMEOUT, "Claude 연결 또는 응답 시간이 초과되었습니다.");
        } catch (RuntimeException e) {
            throw new GenerationException("CLAUDE_RESPONSE_PARSE_ERROR", HttpStatus.BAD_GATEWAY, "Claude 계약 대조 응답을 처리할 수 없습니다.");
        }
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: 종료 사유를 기록하고 완성된 JSON 객체를 추출합니다.
     */
    private String extract(JsonNode root) {
        String stopReason = root.path("stop_reason").asText("");
        if (!"end_turn".equals(stopReason)) {
            log.warn("Claude response stopped: reason={}, output_tokens={}", stopReason,
                    root.path("usage").path("output_tokens").asText("unknown"));
        }
        var parts = root.path("content");
        if (!parts.isArray()) throw new GenerationException("CLAUDE_NO_PARTS", HttpStatus.BAD_GATEWAY, "Claude 응답 본문이 비어 있습니다.");
        var text = new StringBuilder();
        for (var part : parts) {
            if ("text".equals(part.path("type").asText()) && part.path("text").isString())
                text.append(part.path("text").asText());
        }
        String result = text.toString().trim();
        if (result.isBlank()) throw new GenerationException("CLAUDE_EMPTY_TEXT", HttpStatus.BAD_GATEWAY, "Claude가 초안 JSON을 반환하지 않았습니다.");
        if (result.startsWith("```")) {
            int firstLine = result.indexOf('\n');
            int closingFence = result.lastIndexOf("```");
            if (firstLine >= 0 && closingFence > firstLine)
                result = result.substring(firstLine + 1, closingFence).trim();
        }
        int openingBrace = result.indexOf('{');
        int closingBrace = result.lastIndexOf('}');
        if (openingBrace < 0 || closingBrace <= openingBrace)
            throw new GenerationException("max_tokens".equals(stopReason) ? "CLAUDE_INCOMPLETE" : "CLAUDE_INVALID_JSON",
                    HttpStatus.BAD_GATEWAY, "max_tokens".equals(stopReason)
                            ? "Claude 응답 길이 제한으로 초안 JSON이 완성되지 않았습니다."
                            : "Claude 응답에서 초안 JSON 객체를 찾지 못했습니다.");
        JsonNode draft;
        try {
            draft = mapper.readTree(result.substring(openingBrace, closingBrace + 1));
        } catch (RuntimeException invalidJson) {
            if ("max_tokens".equals(stopReason))
                throw new GenerationException("CLAUDE_INCOMPLETE", HttpStatus.BAD_GATEWAY,
                        "Claude 응답 길이 제한으로 초안 JSON이 완성되지 않았습니다.");
            throw invalidJson;
        }
        if (!draft.isObject())
            throw new GenerationException("CLAUDE_INVALID_JSON", HttpStatus.BAD_GATEWAY,
                    "Claude 응답이 JSON 객체가 아닙니다.");
        return mapper.writeValueAsString(draft);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: Claude HTTP 오류를 서버 비밀정보가 노출되지 않는 업무 오류로 변환합니다.
     */
    private String safeErrorDetail(byte[] bytes) {
        try {
            JsonNode root = mapper.readTree(bytes);
            String message = root.path("error").path("message").asText("");
            return message.length() > 700 ? message.substring(0, 700) : message;
        } catch (RuntimeException e) {
            return "";
        }
    }
    private GenerationException upstream(int status, String detail) {
        String suffix = detail.isBlank() ? "" : " Claude: " + detail;
        return switch (status) {
            case 400 -> new GenerationException("CLAUDE_BAD_REQUEST", HttpStatus.BAD_GATEWAY, "Claude 요청 형식을 확인해주세요." + suffix);
            case 401, 403 -> new GenerationException("CLAUDE_AUTH_FAILED", HttpStatus.SERVICE_UNAVAILABLE, "Claude 인증 또는 접근 설정을 확인해주세요." + suffix);
            case 429 -> new GenerationException("CLAUDE_RATE_LIMITED", HttpStatus.SERVICE_UNAVAILABLE, "Claude 사용량 제한입니다. 잠시 후 재시도해주세요." + suffix);
            default -> new GenerationException("CLAUDE_UPSTREAM_ERROR", HttpStatus.BAD_GATEWAY, "Claude 서비스 호출에 실패했습니다." + suffix);
        };
    }
}

