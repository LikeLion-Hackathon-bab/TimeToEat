package com.example.timetoeat.domain.block.service;

import com.example.timetoeat.domain.block.repository.MemberBlockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Set;

/** 차단 여부 확인. 친구 목록·피드·댓글 등 다른 도메인이 이것만 본다(방향 무관). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BlockQueryService {
    private final MemberBlockRepository blocks;

    /** 내가 차단했거나 나를 차단한 회원 id. */
    public Set<Long> blockedEitherWay(Long memberId) {
        if (memberId == null) return Set.of();
        return new HashSet<>(blocks.findCounterpartIds(memberId));
    }

    /** 여러 회원 각각의 {@link #blockedEitherWay}. 쿼리 1번. 빠진 회원은 빈 집합. */
    public java.util.Map<Long, Set<Long>> blockedEitherWayMany(java.util.Collection<Long> memberIds) {
        java.util.Map<Long, Set<Long>> out = new java.util.HashMap<>();
        if (memberIds == null || memberIds.isEmpty()) return out;
        Set<Long> wanted = new HashSet<>(memberIds);
        for (Object[] row : blocks.findPairsOf(wanted)) {
            Long blocker = (Long) row[0], blocked = (Long) row[1];
            if (wanted.contains(blocker)) out.computeIfAbsent(blocker, k -> new HashSet<>()).add(blocked);
            if (wanted.contains(blocked)) out.computeIfAbsent(blocked, k -> new HashSet<>()).add(blocker);
        }
        return out;
    }

    public boolean isBlockedEitherWay(Long a, Long b) {
        if (a == null || b == null || a.equals(b)) return false;
        return blocks.existsBetween(a, b);
    }
}
