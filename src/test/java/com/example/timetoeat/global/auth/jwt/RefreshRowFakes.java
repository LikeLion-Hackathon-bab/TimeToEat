package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.Duration;
import java.util.Collection;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** 가짜 저장소에서 DB 처럼 토큰으로 행을 찾고, 시계를 앞으로 돌리는 시험 도구. */
final class RefreshRowFakes {
    private RefreshRowFakes() {}

    /**
     * 가짜 저장소가 DB 처럼 행을 찾게 한다: 잠그지 않고 지금 토큰·바로 앞 토큰으로 id 를 찾고(findIdByToken,
     * findIdsByPreviousToken), PK 로 행을 돌려준다(findByIdForUpdate). 원문이 없는 행은 해시로 맞춘다(#653). 유예·재사용 판단은 서비스가 행을 보고 한다.
     */
    static void stubLookups(RefreshTokenRepository repo, Supplier<Collection<RefreshToken>> rows) {
        when(repo.findIdByToken(anyString())).thenAnswer(i -> rows.get().stream()
                .filter(r -> r.isCurrent(i.getArgument(0))).map(RefreshToken::getId).findFirst());
        when(repo.findIdsByPreviousToken(anyString())).thenAnswer(i -> rows.get().stream()
                .filter(r -> r.isPrevious(i.getArgument(0))).map(RefreshToken::getId).toList());
        when(repo.findByIdForUpdate(anyLong())).thenAnswer(i -> rows.get().stream()
                .filter(r -> r.getId().equals(i.getArgument(0))).findFirst());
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
