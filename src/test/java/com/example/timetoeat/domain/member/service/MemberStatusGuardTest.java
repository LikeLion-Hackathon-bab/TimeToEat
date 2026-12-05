package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MemberStatusGuardTest {
    private final MemberJpaRepository repo = mock(MemberJpaRepository.class);
    private final AtomicLong now = new AtomicLong(1_000);
    private final MemberStatusGuard guard = new MemberStatusGuard(repo, 5_000, now::get);

    @Test
    void activeMemberPasses() {
        when(repo.findStatusById(1L)).thenReturn(Optional.of(MemberStatus.ACTIVE));
        assertDoesNotThrow(() -> guard.requireActive(1L));
    }

    @Test
    void withdrawnIs401AndSuspendedIs403() {
        when(repo.findStatusById(2L)).thenReturn(Optional.of(MemberStatus.WITHDRAWN));
        when(repo.findStatusById(3L)).thenReturn(Optional.of(MemberStatus.SUSPENDED));
        CustomException w = assertThrows(CustomException.class, () -> guard.requireActive(2L));
        assertEquals(MemberErrorCode.MEMBER_WITHDRAWN, w.getBaseError());
        assertEquals(401, w.getBaseError().getHttpStatus().value());
        CustomException s = assertThrows(CustomException.class, () -> guard.requireActive(3L));
        assertEquals(MemberErrorCode.MEMBER_SUSPENDED, s.getBaseError());
        assertEquals(403, s.getBaseError().getHttpStatus().value());
    }

    @Test
    void missingMemberIsInvalidToken() {
        when(repo.findStatusById(9L)).thenReturn(Optional.empty());
        CustomException e = assertThrows(CustomException.class, () -> guard.requireActive(9L));
        assertEquals(GlobalErrorCode.INVALID_TOKEN, e.getBaseError());
    }

    @Test
    void cachesBrieflyAndEvictTakesEffectAtOnce() {
        when(repo.findStatusById(1L)).thenReturn(Optional.of(MemberStatus.ACTIVE));
        guard.requireActive(1L);
        guard.requireActive(1L);
        verify(repo, times(1)).findStatusById(1L); // 5초 안에는 한 번만 읽는다

        when(repo.findStatusById(1L)).thenReturn(Optional.of(MemberStatus.WITHDRAWN));
        guard.evict(1L); // 탈퇴 처리한 곳이 부른다
        assertThrows(CustomException.class, () -> guard.requireActive(1L));
    }

    @Test
    void cacheExpiresAfterTtl() {
        when(repo.findStatusById(1L)).thenReturn(Optional.of(MemberStatus.ACTIVE));
        guard.requireActive(1L);
        when(repo.findStatusById(1L)).thenReturn(Optional.of(MemberStatus.SUSPENDED));
        now.addAndGet(5_001); // 다른 서버가 바꿨어도 ttl 뒤에는 새 값을 본다
        assertThrows(CustomException.class, () -> guard.requireActive(1L));
    }

    @Test
    void evictDuringReadDoesNotCacheOldStatus() {
        // 요청이 정지 전 상태(ACTIVE)를 읽는 사이 정지가 커밋되고 evict 됐다
        AtomicLong reads = new AtomicLong();
        when(repo.findStatusById(4L)).thenAnswer(i -> {
            if (reads.incrementAndGet() == 1) {
                guard.evict(4L);
                return Optional.of(MemberStatus.ACTIVE);
            }
            return Optional.of(MemberStatus.SUSPENDED);
        });
        assertDoesNotThrow(() -> guard.requireActive(4L)); // 이 요청은 옛 값으로 통과(필터를 이미 지난 요청과 같음)
        CustomException s = assertThrows(CustomException.class, () -> guard.requireActive(4L));
        assertEquals(MemberErrorCode.MEMBER_SUSPENDED, s.getBaseError());
    }
}
