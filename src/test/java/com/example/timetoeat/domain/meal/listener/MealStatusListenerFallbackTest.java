package com.example.timetoeat.domain.meal.listener;

import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.meal.service.MealStatusRowCreator;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 글 작성 뒤 식사 상태 리스너가 한 회원의 실패나 긴 대기 때문에 나머지를 놓치거나 오래 붙잡지 않는지. */
class MealStatusListenerFallbackTest {
    private static final LocalDateTime WHEN = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ArticleCreatedEvent EVENT = new ArticleCreatedEvent(10L, 1L, null, WHEN);

    private final MealStatusService meal = mock(MealStatusService.class);
    private final MealStatusRowCreator rows = mock(MealStatusRowCreator.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final MealStatusOnArticleCreatedListener listener = new MealStatusOnArticleCreatedListener(meal, rows, tags);

    private static CannotAcquireLockException lockWaitTimeout() {
        return new CannotAcquireLockException("x", new RuntimeException(new SQLException("Lock wait timeout exceeded", "40001", 1205)));
    }

    @Test
    void otherExceptionForOneMemberDoesNotStopTheRest() {
        when(tags.findTaggedMemberIdsByArticleId(10L)).thenReturn(List.of(2L, 3L));
        var gone = new CustomException(MemberErrorCode.MEMBER_NOT_FOUND);
        doThrow(gone).when(meal).markAteAll(any(), any());
        doThrow(gone).when(meal).markAteOne(eq(2L), any());

        assertSame(gone, assertThrows(CustomException.class, () -> listener.handle(EVENT)));
        // 묶음이 다른 예외로 실패해도 회원마다 다시 하고, 탈퇴한 2번 뒤의 3번도 저장한다
        verify(meal).markAteOne(1L, WHEN);
        verify(meal).markAteOne(2L, WHEN);
        verify(meal).markAteOne(3L, WHEN);
    }

    @Test
    void rowCreationFailureForOneMemberDoesNotStopTheRest() {
        when(tags.findTaggedMemberIdsByArticleId(10L)).thenReturn(List.of(2L, 3L));
        doThrow(lockWaitTimeout()).when(rows).ensureRow(2L);

        listener.handle(EVENT);

        verify(rows).ensureRow(1L);
        verify(rows).ensureRow(3L);
        verify(meal).markAteAll(any(), eq(WHEN));
    }

    @Test
    void stopsRetryingMembersAfterBudget() {
        listener.budget = Duration.ofMillis(300);
        when(tags.findTaggedMemberIdsByArticleId(10L)).thenReturn(List.of(2L, 3L, 4L, 5L));
        var timeout = lockWaitTimeout();
        doThrow(timeout).when(meal).markAteAll(any(), any());
        // 회원마다 잠금 대기 끝까지 기다렸다 실패한다고 치고 한 명에 200ms
        doAnswer(inv -> { Thread.sleep(200); throw lockWaitTimeout(); }).when(meal).markAteOne(anyLong(), any());

        long t0 = System.nanoTime();
        assertThrows(CannotAcquireLockException.class, () -> listener.handle(EVENT));
        long ms = Duration.ofNanos(System.nanoTime() - t0).toMillis();

        // 5명 × 200ms = 1초를 다 기다리지 않고, 상한(300ms)을 넘긴 뒤에는 새 회원을 시작하지 않는다
        verify(meal, times(2)).markAteOne(anyLong(), any());
        verify(meal, never()).markAteOne(eq(4L), any());
        org.junit.jupiter.api.Assertions.assertTrue(ms < 700, "상한 뒤에도 계속 기다림: " + ms + "ms");
    }
}
