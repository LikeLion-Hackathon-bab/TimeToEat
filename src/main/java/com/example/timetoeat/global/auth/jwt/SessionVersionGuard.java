package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import io.jsonwebtoken.Claims;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 모든 기기 로그아웃 전에 나간 access 토큰을 막는다.
 * access 토큰은 1시간 동안 서버 확인 없이 쓰여서, refresh 행만 지우면 그 시간 동안 다른 기기에서 API 가 열린다.
 * 토큰의 세션 번호(sv)가 회원의 지금 번호보다 작으면 SESSION_REVOKED(401).
 *
 * 요청마다 기본키로 한 칸만 읽고 짧게(기본 5초) 기억한다. 번호를 올린 트랜잭션이 커밋된 뒤 {@link #evict} 를 부르면
 * 다음 요청부터 반영된다. 읽는 도중 evict 가 끼면 그 값은 기억하지 않는다.
 * 서버가 여러 대가 되면 다른 서버에는 최대 캐시 시간만큼 늦게 반영된다.
 */
@Component
public class SessionVersionGuard {
    private record Entry(int version, long at) {}

    private final MemberJpaRepository memberRepo;
    private final long ttlMs;
    private final LongSupplier clock;
    private final ConcurrentHashMap<Long, Entry> cache = new ConcurrentHashMap<>();
    /** evict 할 때마다 오른다. DB 를 읽는 사이 evict 가 있었으면 읽은 값(옛 번호일 수 있음)을 담지 않는다. */
    private final java.util.concurrent.atomic.AtomicLong evictions = new java.util.concurrent.atomic.AtomicLong();
    private static final int MAX_ENTRIES = 10_000;

    @Autowired
    public SessionVersionGuard(MemberJpaRepository memberRepo,
                               @Value("${jwt.session-version-cache-ms:5000}") long ttlMs) {
        this(memberRepo, ttlMs, System::currentTimeMillis);
    }

    public SessionVersionGuard(MemberJpaRepository memberRepo, long ttlMs, LongSupplier clock) {
        this.memberRepo = memberRepo;
        this.ttlMs = ttlMs;
        this.clock = clock;
    }

    /**
     * 토큰의 sv 가 지금 번호보다 작으면 막는다. sv 가 없는 토큰(이 기능 전에 나간 토큰)은 0 으로 본다.
     * 회원 행이 없으면 여기서는 막지 않는다(없는 회원 처리는 원래 하던 곳에 맡긴다).
     */
    public void requireCurrent(Long memberId, Claims claims) {
        int tokenVersion = tokenVersion(claims);
        Integer current = currentVersion(memberId);
        if (current != null && tokenVersion < current) {
            throw new CustomException(GlobalErrorCode.SESSION_REVOKED);
        }
    }

    /** 번호를 올린 트랜잭션이 커밋된 뒤 부른다. 다음 요청부터 새 번호를 본다. */
    public void evict(Long memberId) {
        if (memberId == null) return;
        evictions.incrementAndGet();
        cache.remove(memberId);
    }

    static int tokenVersion(Claims claims) {
        Object raw = claims.get(JwtProvider.SESSION_VERSION_CLAIM);
        if (raw == null) return 0;
        if (raw instanceof Integer i) return i;
        if (raw instanceof Long l && l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) return l.intValue();
        throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
    }

    Integer currentVersion(Long memberId) {
        if (memberId == null) return null;
        long now = clock.getAsLong();
        Entry e = cache.get(memberId);
        if (e != null && now - e.at() < ttlMs) return e.version();
        long seen = evictions.get();
        Integer version = memberRepo.findSessionVersionById(memberId).orElse(null);
        if (version != null && ttlMs > 0 && evictions.get() == seen) {
            if (cache.size() >= MAX_ENTRIES) cache.clear();
            cache.put(memberId, new Entry(version, now));
        }
        return version;
    }
}
