package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.friend.entity.FriendRequest;
import com.example.timetoeat.domain.friend.entity.FriendRequestStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** 친구 요청 상태 규칙과 검색어 이스케이프(#352). */
class FriendRequestRulesTest {
    private static final LocalDateTime T = LocalDateTime.of(2026, 11, 29, 12, 0);

    @Test
    void pendingKeyIsSameForBothDirections() {
        assertEquals("3:9", FriendRequest.pairKey(9L, 3L));
        assertEquals(FriendRequest.pairKey(3L, 9L), FriendRequest.pairKey(9L, 3L));
        assertEquals("3:9", new FriendRequest(9L, 3L, T).getPendingKey());
    }

    @Test
    void closingClearsKeyOnceAndNeverReopens() {
        var r = new FriendRequest(1L, 2L, T);
        r.close(FriendRequestStatus.DECLINED, T.plusMinutes(1));
        assertEquals(FriendRequestStatus.DECLINED, r.getStatus());
        assertNull(r.getPendingKey());
        r.close(FriendRequestStatus.ACCEPTED, T.plusMinutes(2)); // 닫힌 요청은 바뀌지 않는다
        assertEquals(FriendRequestStatus.DECLINED, r.getStatus());
        assertEquals(T.plusMinutes(1), r.getRespondedAt());
        assertEquals(2L, r.otherThan(1L));
        assertEquals(1L, r.otherThan(2L));
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertEquals("a!%b!_c!!", MemberSearchService.escapeLike("a%b_c!"));
        assertEquals("김민준", MemberSearchService.escapeLike("김민준"));
    }

    @Test
    void searchRateLimitIsPerMemberAndSlides() {
        var now = new java.util.concurrent.atomic.AtomicLong(1_000_000);
        var clock = new java.time.Clock() {
            public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            public java.time.Clock withZone(java.time.ZoneId z) { return this; }
            public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
        };
        var limiter = new MemberSearchRateLimiter(clock);
        for (int i = 0; i < MemberSearchRateLimiter.LIMIT_PER_MINUTE; i++) assertTrue(limiter.tryAcquire(1L));
        assertFalse(limiter.tryAcquire(1L));
        assertTrue(limiter.tryAcquire(2L), "다른 회원은 따로 센다");
        now.addAndGet(60_001);
        assertTrue(limiter.tryAcquire(1L), "1분 뒤 다시 된다");
        // 하루 상한: 분당 한도 안에서 나눠도 하루 300번을 넘을 수 없다
        var day = new MemberSearchRateLimiter(clock);
        now.set(86_400_000L * 20000);
        int ok = 0;
        for (int m = 0; m < 10; m++, now.addAndGet(60_001)) for (int i = 0; i < 40; i++) if (day.tryAcquire(7L)) ok++;
        assertEquals(MemberSearchRateLimiter.LIMIT_PER_DAY, ok);
        now.set(86_400_000L * 20001);
        assertTrue(day.tryAcquire(7L), "다음 날 다시 된다");
    }
}
