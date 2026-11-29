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

    public boolean isBlockedEitherWay(Long a, Long b) {
        if (a == null || b == null || a.equals(b)) return false;
        return blocks.existsBetween(a, b);
    }
}
