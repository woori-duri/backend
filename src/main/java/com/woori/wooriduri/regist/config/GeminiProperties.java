/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿 생성에 필요한 Gemini 연결 및 검증 설정을 관리합니다.
 */
package com.woori.wooriduri.regist.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Getter
@Setter
@ConfigurationProperties("ai.gemini")
public class GeminiProperties {
    private String baseUrl = "https://generativelanguage.googleapis.com/v1beta";
    private String model = "gemini-3.5-flash-lite";
    private String apiKey = "";
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration readTimeout = Duration.ofSeconds(90);
    private int maxOutputTokens = 16384;
    private int maxPromptChars = 200000;
    private int maxResponseBytes = 2000000;
    private int maxDays = 3650;
    private Map<String, List<String>> platformEvents = Map.of("ACCOMMODATION", List.of("CHECKOUT"));
}
