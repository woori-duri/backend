/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험 API 요청 횟수 제한이 정한 시간 안에서만 막고, 시간이 지나면 다시 허용하는지 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class TrialRateLimiterTest {
    @Test
    void blocksAfterMaxWithinWindowAndRecovers() {
        var now = new AtomicLong(0);
        var clock = new Clock() {
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
        var limiter = new TrialRateLimiter(clock);
        limiter.check("b", "1.2.3.4", 2, Duration.ofMinutes(1));
        limiter.check("b", "1.2.3.4", 2, Duration.ofMinutes(1));
        assertThrows(ResponseStatusException.class, () -> limiter.check("b", "1.2.3.4", 2, Duration.ofMinutes(1)));
        limiter.check("b", "5.6.7.8", 2, Duration.ofMinutes(1));
        now.set(60_000);
        limiter.check("b", "1.2.3.4", 2, Duration.ofMinutes(1));
    }
}
