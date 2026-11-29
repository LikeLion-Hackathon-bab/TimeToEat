package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.friend.entity.FriendRequest;
import com.example.timetoeat.domain.friend.entity.FriendRequestStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** 친구 요청 상태 규칙과 검색어 이스케이프(#352). */
class FriendRequestRulesTest {
    private static final LocalDateTime T = LocalDateTime.of(2026, 11, 29, 12, 0);

    @Test
    void pendingKeyIsSameForBothDirections() {
        assertEquals("3:9", FriendRequest.pairKey(9L, 3L));
        assertEquals(FriendRequest.pairKey(3L, 9L), FriendRequest.pairKey(9L, 3L));
        assertEquals("3:9", new FriendRequest(9L, 3L, T).getPendingKey());
    }

    @Test
    void closingClearsKeyOnceAndNeverReopens() {
        var r = new FriendRequest(1L, 2L, T);
        r.close(FriendRequestStatus.DECLINED, T.plusMinutes(1));
        assertEquals(FriendRequestStatus.DECLINED, r.getStatus());
        assertNull(r.getPendingKey());
        r.close(FriendRequestStatus.ACCEPTED, T.plusMinutes(2)); // 닫힌 요청은 바뀌지 않는다
        assertEquals(FriendRequestStatus.DECLINED, r.getStatus());
        assertEquals(T.plusMinutes(1), r.getRespondedAt());
        assertEquals(2L, r.otherThan(1L));
        assertEquals(1L, r.otherThan(2L));
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertEquals("a!%b!_c!!", MemberSearchService.escapeLike("a%b_c!"));
        assertEquals("김민준", MemberSearchService.escapeLike("김민준"));
    }
}
