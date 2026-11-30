package com.example.timetoeat.domain.friend.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 회원 검색 횟수 제한(#352). 회원마다 1분 슬라이딩 창 {@value #LIMIT_PER_MINUTE}번, 하루(UTC 날짜) {@value #LIMIT_PER_DAY}번. 서버 1대 기준 메모리.
 * 여러 대로 늘리면 Redis 로 옮긴다. IP 제한은 두지 않았다(앞단 프록시 뒤에서 여러 학생이 같은 출구 IP로 보인다).
 * 화면은 300ms 디바운스라 보통 입력으로는 닿지 않는다. 닉네임을 훑어 회원 목록을 모으는 것을 늦춘다.
 */
@Component
public class MemberSearchRateLimiter {
    static final int LIMIT_PER_MINUTE = 60;
    static final int LIMIT_PER_DAY = 300;
    private static final long DAY_MS = 86_400_000L;
    private static final long WINDOW_MS = 60_000;
    private static final int MAX_TRACKED = 10_000;

    private final Map<Long, Deque<Long>> hits = new ConcurrentHashMap<>();
    /** 회원 → {날짜(epoch day), 그날 횟수} */
    private final Map<Long, long[]> daily = new ConcurrentHashMap<>();
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public MemberSearchRateLimiter() { this(Clock.systemUTC()); }

    MemberSearchRateLimiter(Clock clock) { this.clock = clock; }

    public boolean tryAcquire(Long memberId) {
        long now = clock.millis();
        long day = now / DAY_MS;
        if (hits.size() > MAX_TRACKED) hits.entrySet().removeIf(e -> {
            synchronized (e.getValue()) { return e.getValue().isEmpty() || e.getValue().peekLast() <= now - WINDOW_MS; }
        });
        if (daily.size() > MAX_TRACKED) daily.entrySet().removeIf(e -> e.getValue()[0] != day);
        long[] d = daily.computeIfAbsent(memberId, k -> new long[]{day, 0});
        Deque<Long> q = hits.computeIfAbsent(memberId, k -> new ArrayDeque<>());
        synchronized (q) {
            synchronized (d) {
                if (d[0] != day) { d[0] = day; d[1] = 0; }
                while (!q.isEmpty() && q.peekFirst() <= now - WINDOW_MS) q.pollFirst();
                if (q.size() >= LIMIT_PER_MINUTE || d[1] >= LIMIT_PER_DAY) return false;
                q.addLast(now);
                d[1]++;
                return true;
            }
        }
    }
}
