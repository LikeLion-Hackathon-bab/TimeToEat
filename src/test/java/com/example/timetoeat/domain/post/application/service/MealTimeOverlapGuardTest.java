package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** N-B1: 같은 시간대 밥약 검사. 회원 행을 먼저 잠그고 앞뒤 2시간(열린 구간)을 센다. */
class MealTimeOverlapGuardTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T03:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
    private static final LocalDateTime AT = NOW.plusDays(1);

    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final PostRepository posts = mock(PostRepository.class);
    private final MealTimeOverlapGuard guard = new MealTimeOverlapGuard(members, posts, CLOCK);

    @Test
    void locksMemberThenCountsTwoHoursEachSide() {
        when(posts.findOverlappingMealsLocked(anyLong(), anyLong(), any(), any(), any())).thenReturn(java.util.List.of());
        assertThatCode(() -> guard.requireFree(7L, AT, 3L, MealTimeOverlapGuard.OVERLAP)).doesNotThrowAnyException();

        InOrder order = inOrder(members, posts);
        order.verify(members).findByIdForUpdate(7L);
        order.verify(posts).findOverlappingMealsLocked(eq(7L), eq(3L),
                argThat(from -> from.isAfter(AT.minusHours(2)) && from.isBefore(AT.minusHours(2).plusSeconds(1))),
                eq(AT.plusHours(2)), eq(NOW));
    }

    @Test
    void overlapIs409WithGivenReason() {
        when(posts.findOverlappingMealsLocked(anyLong(), anyLong(), any(), any(), any())).thenReturn(java.util.List.of(9L));
        assertThatThrownBy(() -> guard.requireFree(7L, AT, 3L, MealTimeOverlapGuard.APPLICANT_OVERLAP))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409")
                .hasMessageContaining(MealTimeOverlapGuard.APPLICANT_OVERLAP);
    }
}
