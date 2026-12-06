/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 로그인 없이 쓰는 도입 전 체험 API가 한 접속지에서 짧은 시간에 너무 많이 불리지 않도록 서버 메모리에서 요청 횟수를 셉니다.
 */
package com.woori.wooriduri.regist.service;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TrialRateLimiter {
    private static final int MAX_KEYS = 10_000;
    private final Map<String, ArrayDeque<Long>> hits = new ConcurrentHashMap<>();
    private final Clock clock;

    public TrialRateLimiter() {
        this(Clock.systemUTC());
    }

    TrialRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** window 안에서 max번을 넘으면 429를 던집니다. 서버별로 따로 셉니다. */
    public void check(String bucket, String client, int max, Duration window) {
        long now = clock.millis();
        if (hits.size() > MAX_KEYS) hits.clear();
        var queue = hits.computeIfAbsent(bucket + ":" + client, k -> new ArrayDeque<>());
        synchronized (queue) {
            while (!queue.isEmpty() && now - queue.peekFirst() >= window.toMillis()) queue.pollFirst();
            if (queue.size() >= max) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.");
            }
            queue.addLast(now);
        }
    }
}
