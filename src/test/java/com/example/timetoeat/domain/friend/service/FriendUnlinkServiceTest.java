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
        verify(repo).insertIgnore(eq(4L), eq(9L), any());
    }

    @Test
    void alreadyUnlinkedIsSuccessWithoutWrite() {
        when(repo.isUnlinked(1L, 2L)).thenReturn(true);
        assertDoesNotThrow(() -> svc.removeFriend(1L, 2L));
        verify(repo, never()).insertIgnore(anyLong(), anyLong(), any());
    }

    @Test
    void notFriendIs404() {
        var e = assertThrows(CustomException.class, () -> svc.removeFriend(1L, 2L));
        assertEquals(404, e.getBaseError().getHttpStatus().value());
        assertEquals("FRIEND_NOT_FOUND", e.getBaseError().getCode());
        verify(repo, never()).insertIgnore(anyLong(), anyLong(), any());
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
    void unlinkAndRelinkDoNotCheckFriendship() {
        svc.unlink(7L, 3L);
        verify(repo).insertIgnore(eq(3L), eq(7L), any());
        svc.relink(7L, 3L);
        verify(repo).deletePair(3L, 7L);
        verifyNoInteractions(dir);
        assertThrows(IllegalArgumentException.class, () -> svc.unlink(3L, 3L));
    }

    private static <T> T eq(T v) { return org.mockito.ArgumentMatchers.eq(v); }
}
