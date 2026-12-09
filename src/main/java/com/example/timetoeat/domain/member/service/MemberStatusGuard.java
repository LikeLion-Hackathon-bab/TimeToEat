package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.util.EvictableTtlCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.function.LongSupplier;

/**
 * 토큰이 있어도 ACTIVE 가 아닌 회원은 막는다. access 토큰은 1시간 동안 서버 확인 없이 쓰이므로
 * 탈퇴·정지가 바로 먹히려면 요청마다 상태를 봐야 한다.
 *
 * 요청마다 기본키로 상태 한 칸만 읽고, 짧게(기본 5초) 기억한다. 서버가 한 대라 상태를 바꾸는 곳에서
 * {@link #evict} 를 부르면 바로 반영된다. 여러 대가 되면 그 사이 최대 ttl 만큼 늦을 수 있다.
 */
@Component
public class MemberStatusGuard {
    private static final int MAX_ENTRIES = 10_000;

    private final MemberJpaRepository memberRepo;
    private final EvictableTtlCache<Long, MemberStatus> cache;

    @org.springframework.beans.factory.annotation.Autowired
    public MemberStatusGuard(MemberJpaRepository memberRepo,
                             @Value("${member.status-cache-ms:5000}") long ttlMs) {
        this(memberRepo, ttlMs, System::currentTimeMillis);
    }

    public MemberStatusGuard(MemberJpaRepository memberRepo, long ttlMs, LongSupplier clock) {
        this.memberRepo = memberRepo;
        this.cache = new EvictableTtlCache<>(ttlMs, MAX_ENTRIES, clock);
    }

    /** 회원이 없으면(지워진 행) INVALID_TOKEN, 탈퇴면 MEMBER_WITHDRAWN(401), 정지면 MEMBER_SUSPENDED(403). */
    public void requireActive(Long memberId) {
        MemberStatus status = statusOf(memberId);
        if (status == null) throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        switch (status) {
            case ACTIVE -> { }
            case WITHDRAWN -> throw new CustomException(MemberErrorCode.MEMBER_WITHDRAWN);
            case SUSPENDED -> throw new CustomException(MemberErrorCode.MEMBER_SUSPENDED);
        }
    }

    /** 상태를 바꾼 트랜잭션이 커밋된 뒤 부른다. 다음 요청부터 새 상태를 본다. */
    public void evict(Long memberId) {
        cache.evict(memberId);
    }

    MemberStatus statusOf(Long memberId) {
        return cache.get(memberId, memberRepo::findStatusById);
    }
}
