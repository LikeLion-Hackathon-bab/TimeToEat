package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.friend.repository.FriendUnlinkRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** DELETE /friends/{id}: 친구면 끊고(204), 이미 끊었으면 그대로 204, 친구가 아니면 404, 나 자신·잘못된 id는 400. */
class FriendUnlinkServiceTest {
    private final FriendUnlinkRepository repo = mock(FriendUnlinkRepository.class);
    private final FriendDirectory dir = mock(FriendDirectory.class);
    private final FriendUnlinkService svc = new FriendUnlinkService(repo, dir,
            Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Seoul")));

    @Test
    void friendIsUnlinkedWithLowHighOrder() {
        when(dir.areFriends(9L, 4L)).thenReturn(true);
        svc.removeFriend(9L, 4L);
        verify(repo).insertIgnore(eq(4L), eq(9L), eq(9L), any());
    }

    @Test
    void alreadyUnlinkedIsSuccessWithoutWrite() {
        when(repo.isUnlinked(1L, 2L)).thenReturn(true);
        assertDoesNotThrow(() -> svc.removeFriend(1L, 2L));
        verify(repo, never()).insertIgnore(anyLong(), anyLong(), anyLong(), any());
    }

    @Test
    void notFriendIs404() {
        var e = assertThrows(CustomException.class, () -> svc.removeFriend(1L, 2L));
        assertEquals(404, e.getBaseError().getHttpStatus().value());
        assertEquals("FRIEND_NOT_FOUND", e.getBaseError().getCode());
        verify(repo, never()).insertIgnore(anyLong(), anyLong(), anyLong(), any());
    }

    @Test
    void selfOrBadIdIs400() {
        for (Long other : new Long[]{1L, 0L, -3L, null}) {
            var e = assertThrows(CustomException.class, () -> svc.removeFriend(1L, other));
            assertEquals(400, e.getBaseError().getHttpStatus().value());
        }
        verifyNoInteractions(repo);
    }

    @Test
    void demoOnlyPairCannotBeUnlinked() {
        when(dir.areFriends(1L, 2L)).thenReturn(true);
        when(dir.isDemoPairOnly(1L, 2L)).thenReturn(true);
        var e = assertThrows(CustomException.class, () -> svc.removeFriend(1L, 2L));
        assertEquals("FRIEND_DEMO_PAIR", e.getBaseError().getCode());
        verify(repo, never()).insertIgnore(anyLong(), anyLong(), anyLong(), any());
    }

    @Test
    void unlinkDoesNotCheckFriendshipAndKeepsWhoUnlinked() {
        svc.unlink(7L, 3L);
        verify(repo).insertIgnore(eq(3L), eq(7L), eq(7L), any());
        verifyNoInteractions(dir);
        assertThrows(IllegalArgumentException.class, () -> svc.unlink(3L, 3L));
    }

    private static com.example.timetoeat.domain.friend.entity.FriendUnlink row(long by, java.time.LocalDateTime at) {
        var u = mock(com.example.timetoeat.domain.friend.entity.FriendUnlink.class);
        when(u.getUnlinkedBy()).thenReturn(by);
        when(u.getCreatedAt()).thenReturn(at);
        return u;
    }

    @Test
    void relinkAllowedOnlyWhenUnlinkerRedeemsOrCodeIsNewer() {
        var at = java.time.LocalDateTime.of(2026, 11, 29, 12, 0);
        // B(2)가 A(1)를 끊음
        var unlinked = row(2L, at);
        when(repo.findPair(any(), any())).thenReturn(java.util.Optional.of(unlinked));

        assertFalse(svc.mayRelinkOnRedeem(2L, 1L, at.minusDays(1)), "끊긴 A가 끊기 전 B 코드 등록");
        assertTrue(svc.mayRelinkOnRedeem(2L, 1L, at.plusMinutes(1)), "끊은 뒤 B가 새로 만든 코드");
        assertTrue(svc.mayRelinkOnRedeem(1L, 2L, at.minusDays(1)), "끊은 B가 직접 A의 옛 코드 등록");

        when(repo.findPair(any(), any())).thenReturn(java.util.Optional.empty());
        assertTrue(svc.mayRelinkOnRedeem(2L, 1L, at.minusDays(1)), "끊은 적 없음");

        svc.relink(2L, 1L);
        verify(repo).deletePair(1L, 2L);
    }

    private static <T> T eq(T v) { return org.mockito.ArgumentMatchers.eq(v); }
}
