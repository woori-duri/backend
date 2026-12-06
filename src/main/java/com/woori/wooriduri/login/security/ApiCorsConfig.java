/**
 * 담당자: 김다윤
 * 날짜: 2026-12-06
 * 기능: 지정된 프론트 주소의 쿠키 인증 API 요청과 사전 요청을 인증 검사보다 먼저 처리합니다.
 */
package com.woori.wooriduri.login.security;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class ApiCorsConfig {
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-06
     * 기능: 허용된 출처에만 쿠키와 CORS 응답 헤더를 제공하고 OPTIONS 사전 요청을 먼저 처리합니다.
     */
    @Bean
    public FilterRegistrationBean<CorsFilter> apiCorsFilter(
            @Value("${app.cors.allowed-origins}") String allowedOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim).filter(origin -> !origin.isEmpty()).toList());
        configuration.setAllowCredentials(true);
        configuration.validateAllowCredentials();
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"));
        configuration.setAllowedHeaders(List.of("Content-Type", "Authorization", "Accept"));
        configuration.setMaxAge(600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
