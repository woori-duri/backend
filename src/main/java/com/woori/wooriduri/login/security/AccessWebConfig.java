/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 접근 규칙 검사를 모든 /api 요청에 연결합니다.
 */
package com.woori.wooriduri.login.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AccessWebConfig implements WebMvcConfigurer {
    private final RoleAccessInterceptor interceptor;

    public AccessWebConfig(RoleAccessInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns("/api/**");
    }
}
