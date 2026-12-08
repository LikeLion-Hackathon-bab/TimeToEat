package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.entity.RefreshToken;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.Duration;
import java.util.Collection;
import java.util.Date;
import java.util.Optional;

/** 가짜 저장소에서 DB 처럼 유예 중인 이전 토큰으로 행을 찾고, 시계를 앞으로 돌리는 시험 도구. */
final class RefreshRowFakes {
    private RefreshRowFakes() {}

    /** findByPreviousTokenForUpdate 의 DB 조건(previous_token = ? and previous_valid_until > ?)과 같다. */
    static Optional<RefreshToken> byPreviousToken(Collection<RefreshToken> rows, String token, Date now) {
        return rows.stream().filter(r -> {
            Object prev = ReflectionTestUtils.getField(r, "previousToken");
            Date until = (Date) ReflectionTestUtils.getField(r, "previousValidUntil");
            return token.equals(prev) && until != null && until.after(now);
        }).findFirst();
    }

    /** findReplayedForUpdate 의 DB 조건(previous_token = ? and previous_valid_until <= ?)과 같다. */
    static Optional<RefreshToken> byReplayed(Collection<RefreshToken> rows, String token, Date now) {
        return rows.stream().filter(r -> {
            Object prev = ReflectionTestUtils.getField(r, "previousToken");
            Date until = (Date) ReflectionTestUtils.getField(r, "previousValidUntil");
            return token.equals(prev) && until != null && !until.after(now);
        }).findFirst();
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) { this.now = start; }

        void advance(Duration d) { now = now.plus(d); }

        @Override public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }

        @Override public Clock withZone(ZoneId zone) { return this; }

        @Override public Instant instant() { return now; }
    }
}
