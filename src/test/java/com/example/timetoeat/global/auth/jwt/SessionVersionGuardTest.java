package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class SessionVersionGuardTest {
    private MemberJpaRepository repo;
    private final AtomicInteger dbVersion = new AtomicInteger(0);
    private final AtomicLong now = new AtomicLong(1_000_000);
    private SessionVersionGuard guard;

    @BeforeEach
    void setUp() {
        repo = mock(MemberJpaRepository.class);
        when(repo.findSessionVersionById(anyLong())).thenAnswer(i -> Optional.of(dbVersion.get()));
        guard = new SessionVersionGuard(repo, 5_000, now::get);
    }

    private static Claims claims(Object sv) {
        var b = Jwts.claims().subject("7");
        if (sv != null) b.add(JwtProvider.SESSION_VERSION_CLAIM, sv);
        return b.build();
    }

    private static GlobalErrorCode codeOf(Runnable r) {
        CustomException e = assertThrows(CustomException.class, r::run);
        return (GlobalErrorCode) e.getBaseError();
    }

    @Test
    void 지금_번호와_같거나_큰_토큰은_통과() {
        dbVersion.set(2);
        guard.requireCurrent(7L, claims(2));
        guard.requireCurrent(7L, claims(3L));
    }

    @Test
    void 작은_번호와_sv_없는_옛_토큰은_막는다() {
        dbVersion.set(1);
        assertEquals(GlobalErrorCode.SESSION_REVOKED, codeOf(() -> guard.requireCurrent(7L, claims(0))));
        assertEquals(GlobalErrorCode.SESSION_REVOKED, codeOf(() -> guard.requireCurrent(7L, claims(null))));
    }

    @Test
    void sv_없는_토큰은_번호가_0인_동안_통과() {
        guard.requireCurrent(7L, claims(null));
    }

    @Test
    void sv_모양이_틀리면_INVALID_TOKEN() {
        assertEquals(GlobalErrorCode.INVALID_TOKEN, codeOf(() -> guard.requireCurrent(7L, claims("1"))));
    }

    @Test
    void 캐시는_ttl_동안_쓰고_evict_하면_바로_새_번호() {
        guard.requireCurrent(7L, claims(0));
        dbVersion.set(1);
        guard.requireCurrent(7L, claims(0)); // 캐시된 0
        verify(repo, times(1)).findSessionVersionById(7L);
        guard.evict(7L);
        assertEquals(GlobalErrorCode.SESSION_REVOKED, codeOf(() -> guard.requireCurrent(7L, claims(0))));
        verify(repo, times(2)).findSessionVersionById(7L);
    }

    @Test
    void ttl이_지나면_다시_읽는다() {
        guard.requireCurrent(7L, claims(0));
        dbVersion.set(1);
        now.addAndGet(5_001);
        assertEquals(GlobalErrorCode.SESSION_REVOKED, codeOf(() -> guard.requireCurrent(7L, claims(0))));
    }

    @Test
    void 회원_행이_없으면_여기서는_막지_않는다() {
        when(repo.findSessionVersionById(9L)).thenReturn(Optional.empty());
        guard.requireCurrent(9L, claims(0));
    }

    @Test
    void 발급한_access_토큰에_회원의_세션_번호가_담긴다() {
        JwtProvider provider = new JwtProvider("0123456789abcdef0123456789abcdef0123456789abcdef");
        org.springframework.test.util.ReflectionTestUtils.setField(provider, "accessTockenExpiration", 3_600_000);
        var m = com.example.timetoeat.domain.member.entity.MemberEntity.builder().id(7L).username("m").email("m@t")
                .role(com.example.timetoeat.global.auth.model.Role.ROLE_MEMBER).sessionVersion(4).build();
        Claims c = provider.validateAccess(provider.generateAccessToken(m, new java.util.Date()));
        assertEquals(4, SessionVersionGuard.tokenVersion(c));
    }

    @Test
    void 읽는_도중_evict가_끼면_읽은_옛_번호를_기억하지_않는다() {
        // 요청이 옛 번호(0)를 읽는 사이 모든 기기 로그아웃이 커밋되고 evict 됐다
        when(repo.findSessionVersionById(7L)).thenAnswer(i -> {
            guard.evict(7L);
            dbVersion.set(1);
            return Optional.of(0);
        }).thenAnswer(i -> Optional.of(dbVersion.get()));
        guard.requireCurrent(7L, claims(0)); // 이 요청은 옛 값으로 통과(필터를 이미 지난 요청과 같음)
        assertEquals(GlobalErrorCode.SESSION_REVOKED, codeOf(() -> guard.requireCurrent(7L, claims(0))));
    }

    @Test
    void 모든_기기_로그아웃과_겹친_읽기가_옛_번호를_남기지_않는다() throws Exception {
        guard = new SessionVersionGuard(repo, 60_000, now::get);
        for (int round = 0; round < 1_000; round++) {
            int before = dbVersion.get();
            Thread reader = new Thread(() -> guard.requireCurrent(7L, claims(Integer.MAX_VALUE)));
            reader.start();
            dbVersion.incrementAndGet(); // 번호를 올리고
            guard.evict(7L);             // 커밋 뒤 evict
            reader.join();
            assertEquals(GlobalErrorCode.SESSION_REVOKED, codeOf(() -> guard.requireCurrent(7L, claims(before))),
                    "round " + round);
        }
    }
}
