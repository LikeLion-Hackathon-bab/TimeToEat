package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 직원별로 없는 코드를 넣은 횟수를 1분 창으로 센다(서버 1대 기준 메모리, #355).
 * 1분에 10번 틀리면 1분 동안 확인·승인을 막는다. 맞는 코드는 세지 않는다.
 * 6자리 코드(100만 가지)를 차례로 넣어 남의 쿠폰을 승인하지 못하게 한다.
 */
@Component
public class StaffCodeAttemptLimiter {

    static final int MAX_FAILS_PER_MINUTE = 10;
    private static final long WINDOW_MS = 60_000;
    private static final int MAX_TRACKED = 10_000;

    private final Map<Long, Deque<Long>> fails = new ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public StaffCodeAttemptLimiter() { this(Clock.systemUTC()); }

    StaffCodeAttemptLimiter(Clock clock) { this.clock = clock; }

    /** 최근 1분에 너무 많이 틀렸으면 429 */
    public void check(Long staffMemberId) {
        Deque<Long> q = fails.get(staffMemberId);
        if (q == null) return;
        long now = clock.millis();
        synchronized (q) {
            trim(q, now);
            if (q.size() >= MAX_FAILS_PER_MINUTE) throw new CustomException(CouponErrorCode.TOO_MANY_CODE_ATTEMPTS);
        }
    }

    public void fail(Long staffMemberId) {
        long now = clock.millis();
        if (fails.size() > MAX_TRACKED) fails.entrySet().removeIf(e -> {
            synchronized (e.getValue()) { trim(e.getValue(), now); return e.getValue().isEmpty(); }
        });
        Deque<Long> q = fails.computeIfAbsent(staffMemberId, k -> new ArrayDeque<>());
        synchronized (q) {
            trim(q, now);
            q.addLast(now);
        }
    }

    private static void trim(Deque<Long> q, long now) {
        while (!q.isEmpty() && q.peekFirst() <= now - WINDOW_MS) q.pollFirst();
    }
}
