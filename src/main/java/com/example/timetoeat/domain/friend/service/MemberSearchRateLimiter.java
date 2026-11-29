package com.example.timetoeat.domain.friend.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 회원 검색 횟수 제한(#352). 회원마다 1분 슬라이딩 창, 서버 1대 기준 메모리.
 * 화면은 300ms 디바운스라 보통 입력으로는 닿지 않는다. 닉네임을 훑어 회원 목록을 모으는 것을 늦춘다.
 */
@Component
public class MemberSearchRateLimiter {
    static final int LIMIT_PER_MINUTE = 60;
    private static final long WINDOW_MS = 60_000;
    private static final int MAX_TRACKED = 10_000;

    private final Map<Long, Deque<Long>> hits = new ConcurrentHashMap<>();
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public MemberSearchRateLimiter() { this(Clock.systemUTC()); }

    MemberSearchRateLimiter(Clock clock) { this.clock = clock; }

    public boolean tryAcquire(Long memberId) {
        long now = clock.millis();
        if (hits.size() > MAX_TRACKED) hits.entrySet().removeIf(e -> {
            synchronized (e.getValue()) { return e.getValue().isEmpty() || e.getValue().peekLast() <= now - WINDOW_MS; }
        });
        Deque<Long> q = hits.computeIfAbsent(memberId, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() <= now - WINDOW_MS) q.pollFirst();
            if (q.size() >= LIMIT_PER_MINUTE) return false;
            q.addLast(now);
            return true;
        }
    }
}
