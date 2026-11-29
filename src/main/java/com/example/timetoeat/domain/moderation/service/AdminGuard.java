package com.example.timetoeat.domain.moderation.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.moderation.exception.ModerationErrorCode;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 관리자 확인. URL 규칙(hasRole ADMIN)은 토큰에 든 역할만 본다. 역할을 내린 뒤에도 남은 토큰(최대 1시간)으로
 * 관리자 API를 쓰지 못하게 DB 역할을 한 번 더 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminGuard {
    private final MemberJpaRepository members;

    public void requireAdmin(Long memberId) {
        boolean ok = memberId != null && members.findById(memberId)
                .map(m -> m.getRole() == Role.ROLE_ADMIN && m.isActive())
                .orElse(false);
        if (!ok) {
            log.warn("admin api denied: memberId={}", memberId); // 보안 기록(누가 관리자 API를 시도했는지)
            throw new CustomException(ModerationErrorCode.NOT_ADMIN);
        }
    }
}
