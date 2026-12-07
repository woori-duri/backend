/**
 * 담당자: 최윤하
 * 날짜: 2026-12-07
 * 기능: 검증된 은행 사용자 요청을 정보계 리포트와 금융 AI 분석 경로로 전달합니다.
 */
package com.woori.wooriduri.analytics.controller;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import com.woori.wooriduri.login.security.LoginPrincipal;

@RestController
@RequestMapping("/api/reports/analytics")
public class BankReportController {
    private static final List<String> REPORT_FILTERS =
            List.of("start_date", "end_date", "industry", "platform_id", "merchant_id", "horizon");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    private final URI analyticsUrl;
    private final String internalKey;

    public BankReportController(
            @Value("${APP_ANALYTICS_URL:${app.analytics.url:http://127.0.0.1:8000}}") URI analyticsUrl,
            @Value("${ANALYTICS_INTERNAL_KEY:}") String internalKey) {
        this.analyticsUrl = analyticsUrl;
        this.internalKey = internalKey;
    }

    /**
     * 담당자: 최윤하
     * 날짜: 2026-12-06
     * 기능: 서버가 확인한 은행 역할만 내부 키와 함께 분석 서버로 보냅니다.
     */
    @GetMapping("/{report:filters|statistics|models|forecast|anomalies|merchant-clustering|payment-clustering|association-rules}")
    public ResponseEntity<byte[]> getReport(@PathVariable("report") String report, HttpServletRequest request) {
        return forward(buildRequest(report, request, bankRole(request)));
    }

    /**
     * 담당자: 최윤하
     * 날짜: 2026-12-07
     * 기능: 은행 로그인 역할과 검증된 질문 하나를 금융 AI 서버로 전달합니다.
     */
    @PostMapping(value = "/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> chat(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String role = bankRole(request);
        if (body.size() != 1 || !(body.get("question") instanceof String question)
                || question.isBlank() || question.codePointCount(0, question.length()) > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid question");
        }
        var target = UriComponentsBuilder.fromUri(analyticsUrl).pathSegment("api", "analytics", "chat").build().toUri();
        byte[] payload = JSON.writeValueAsBytes(Map.of("question", question.strip()));
        return forward(HttpRequest.newBuilder(target)
                .timeout(Duration.ofSeconds(210))
                .header("Accept", MediaType.APPLICATION_JSON_VALUE)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("X-Analytics-Key", internalKey)
                .header("X-Analytics-Role", role)
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build());
    }

    /**
     * 담당자: 최윤하
     * 날짜: 2026-12-07
     * 기능: 세션이 확인한 은행 역할과 서비스 인증 설정을 검사합니다.
     */
    private String bankRole(HttpServletRequest request) {
        if (!(request.getUserPrincipal() instanceof LoginPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        switch (principal.role()) {
            case BANK_REGISTRAR, BANK_APPROVER, BANK_OPERATOR, SUPER_ADMIN -> { }
            default -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (internalKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Analytics credentials are unavailable");
        }
        return principal.role().name();
    }

    /**
     * 담당자: 최윤하
     * 날짜: 2026-12-07
     * 기능: 기존 내부 리포트 응답 정책으로 정보계 응답을 중계합니다.
     */
    private ResponseEntity<byte[]> forward(HttpRequest outbound) {
        try {
            var response = client.send(outbound, HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status != 200 && status != 422 && status != 503) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Unexpected analytics response");
            }
            return ResponseEntity.status(status)
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(response.body());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Analytics service is unavailable");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Analytics request was interrupted");
        }
    }

    private HttpRequest buildRequest(String report, HttpServletRequest request, String role) {
        var target = UriComponentsBuilder.fromUri(analyticsUrl).pathSegment("api", "analytics", report);
        var variables = new HashMap<String, String>();
        for (String name : REPORT_FILTERS) {
            String value = "horizon".equals(name) && !"forecast".equals(report) ? null : request.getParameter(name);
            if (value != null) {
                target.queryParam(name, "{" + name + "}");
                variables.put(name, value);
            }
        }
        return HttpRequest.newBuilder(target.encode().buildAndExpand(variables).toUri())
                .timeout(Duration.ofSeconds(45))
                .header("Accept", MediaType.APPLICATION_JSON_VALUE)
                .header("X-Analytics-Key", internalKey)
                .header("X-Analytics-Role", role)
                .GET()
                .build();
    }
}
