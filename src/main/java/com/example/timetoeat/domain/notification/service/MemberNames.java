package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 알림 문구에 넣는 회원 이름. 알림 기록기들이 함께 쓴다.
 * id 가 없거나, 회원이 없거나(탈퇴 정리 뒤), 이름이 비었으면 "친구"라고 부른다.
 */
@Component
@RequiredArgsConstructor
public class MemberNames {
    static final String FALLBACK = "친구";

    private final MemberJpaRepository members;

    public String of(Long memberId) {
        if (memberId == null) return FALLBACK;
        return members.findById(memberId)
                .map(MemberEntity::getUsername)
                .filter(n -> !n.isBlank())
                .orElse(FALLBACK);
    }
}
