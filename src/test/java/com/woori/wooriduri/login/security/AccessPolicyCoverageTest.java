/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 서버에 등록된 모든 /api 주소에 접근 규칙이 있는지 확인해, 규칙을 빠뜨린 새 API를 테스트에서 찾아냅니다.
 */
package com.woori.wooriduri.login.security;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest
class AccessPolicyCoverageTest {
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @Autowired AccessPolicy policy;

    @Test
    void 모든_API에_접근_규칙이_있다() {
        List<String> missing = new ArrayList<>();
        mappings.getHandlerMethods().keySet().forEach(info -> {
            var methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/api/")) continue;
                String sample = pattern.replaceAll("\\{[^}]+}", "1");
                for (RequestMethod m : methods) {
                    if (policy.find(m.name(), sample).isEmpty()) missing.add(m + " " + pattern);
                }
                if (methods.isEmpty()) missing.add("(모든 방식) " + pattern);
            }
        });
        assertTrue(missing.isEmpty(), "접근 규칙이 없는 API: " + missing);
    }
}
