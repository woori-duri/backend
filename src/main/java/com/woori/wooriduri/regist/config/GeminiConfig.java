/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿 생성에 사용하는 Gemini HTTP 클라이언트를 구성합니다.
 */
package com.woori.wooriduri.regist.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import java.net.http.HttpClient;

@Configuration
@EnableConfigurationProperties(GeminiProperties.class)
public class GeminiConfig {
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: 등록 기능 전용 HTTP 클라이언트의 연결 시간과 응답 제한 시간을 구성합니다.
     */
    @Bean
    public RestClient geminiRestClient(GeminiProperties properties) {
        var http = HttpClient.newBuilder().connectTimeout(properties.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(properties.getReadTimeout());
        return RestClient.builder().baseUrl(properties.getBaseUrl()).requestFactory(factory).build();
    }
}
