/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: Gemini API를 호출하고 통신 오류와 응답 크기를 처리합니다.
 */
package com.woori.wooriduri.regist.client;

import com.woori.wooriduri.regist.config.GeminiProperties;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.service.PromptBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;

@Component
public class GeminiClient {
    private final RestClient client;
    private final GeminiProperties properties;
    private final ObjectMapper mapper;
    public GeminiClient(@Qualifier("geminiRestClient") RestClient client,
                        GeminiProperties properties, ObjectMapper mapper) {
        this.client = client; this.properties = properties; this.mapper = mapper;
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: Gemini에 등록 템플릿 생성을 요청하고 응답 크기 및 통신 실패를 처리합니다.
     */
    public String generate(String prompt, JsonNode schema) {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            throw new GenerationException("GEMINI_NOT_CONFIGURED", HttpStatus.SERVICE_UNAVAILABLE,
                    "Gemini API 키 설정이 필요합니다.");
        }
        var body = Map.of("systemInstruction", Map.of("parts", List.of(Map.of("text", PromptBuilder.INSTRUCTIONS))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of("responseMimeType", "application/json",
                        "responseJsonSchema", schema, "maxOutputTokens", properties.getMaxOutputTokens()));
        try {
            return client.post().uri("/models/{model}:generateContent", properties.getModel())
                    .header("x-goog-api-key", properties.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status != 200) throw upstream(status);
                        byte[] bytes = response.getBody().readNBytes(properties.getMaxResponseBytes() + 1);
                        if (bytes.length == 0 || bytes.length > properties.getMaxResponseBytes())
                            throw GenerationException.invalid();
                        return extract(mapper.readTree(bytes));
                    });
        } catch (GenerationException e) { throw e;
        } catch (ResourceAccessException e) {
            throw new GenerationException("GEMINI_UNAVAILABLE", HttpStatus.GATEWAY_TIMEOUT,
                    "Gemini 연결 또는 응답 시간이 초과되었습니다.");
        } catch (RuntimeException e) { throw GenerationException.invalid(); }
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: Gemini 응답의 차단 여부와 완료 상태를 검사하고 생성된 JSON을 추출합니다.
     */
    private String extract(JsonNode root) {
        if (root.path("promptFeedback").has("blockReason"))
            throw new GenerationException("GEMINI_BLOCKED", HttpStatus.BAD_GATEWAY, "Gemini 응답이 차단되었습니다.");
        var candidates = root.path("candidates");
        if (!candidates.isArray() || candidates.size() != 1) throw GenerationException.invalid();
        var candidate = candidates.get(0);
        if (!"STOP".equals(candidate.path("finishReason").asText())) throw GenerationException.invalid();
        var parts = candidate.path("content").path("parts");
        if (!parts.isArray()) throw GenerationException.invalid();
        var text = new StringBuilder();
        for (var part : parts) {
            if (!part.path("thought").asBoolean(false) && part.path("text").isString())
                text.append(part.path("text").asText());
        }
        if (text.toString().isBlank()) throw GenerationException.invalid();
        return text.toString();
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: Gemini HTTP 오류를 서버 비밀정보가 노출되지 않는 업무 오류로 변환합니다.
     */
    private GenerationException upstream(int status) {
        return switch (status) {
            case 400 -> new GenerationException("GEMINI_BAD_REQUEST", HttpStatus.BAD_GATEWAY, "Gemini 요청 형식을 확인해주세요.");
            case 401, 403 -> new GenerationException("GEMINI_AUTH_FAILED", HttpStatus.SERVICE_UNAVAILABLE, "Gemini 인증 또는 접근 설정을 확인해주세요.");
            case 429 -> new GenerationException("GEMINI_RATE_LIMITED", HttpStatus.SERVICE_UNAVAILABLE, "Gemini 사용량 제한입니다. 잠시 후 재시도해주세요.");
            default -> new GenerationException("GEMINI_UPSTREAM_ERROR", HttpStatus.BAD_GATEWAY, "Gemini 서비스 호출에 실패했습니다.");
        };
    }
}
