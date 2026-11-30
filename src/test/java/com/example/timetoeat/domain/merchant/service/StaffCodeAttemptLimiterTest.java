package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class StaffCodeAttemptLimiterTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-30T00:00:00Z"));
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    private final StaffCodeAttemptLimiter limiter = new StaffCodeAttemptLimiter(clock);

    @Test
    void tenFailsInAMinuteBlockOnlyThatStaffUntilTheWindowPasses() {
        for (int i = 0; i < 9; i++) limiter.fail(1L);
        limiter.check(1L);
        limiter.fail(1L);
        var e = assertThrows(CustomException.class, () -> limiter.check(1L));
        assertEquals(CouponErrorCode.TOO_MANY_CODE_ATTEMPTS, e.getBaseError());
        limiter.check(2L);

        now.set(now.get().plus(Duration.ofSeconds(61)));
        limiter.check(1L);
    }
}
