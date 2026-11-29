package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.friend.repository.FriendUnlinkRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.global.auth.demo.DemoAccounts;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/** 친구 = 추천 코드 수령 관계만(최대 30명). 빈자리를 다른 회원으로 채우지 않는다. 시연 회원끼리는 서로 친구. */
class FriendDirectoryTest {
    private static MemberEntity m(long id) { return MemberEntity.builder().id(id).username("m" + id).email("m" + id + "@qa.test").build(); }
    private static FriendUnlinkRepository noUnlinks() { return mock(FriendUnlinkRepository.class); }
    private static MemberEntity demo(long id, int account) {
        return MemberEntity.builder().id(id).username("d" + account).email(DemoAccounts.email(account)).build();
    }

    @Test
    void onlyReferralFriendsNewestFirstNoFill() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        when(referrals.findFriendIds(1L)).thenReturn(Set.of(500L, 7L));
        when(members.findAllById(any())).thenReturn(List.of(m(7), m(500)));
        when(members.findById(1L)).thenReturn(Optional.of(m(1)));

        var ids = new FriendDirectory(members, referrals, noUnlinks()).friendIdsOf(1L);

        assertEquals(List.of(500L, 7L), ids, "추천 친구만, 최근 친구부터");
        verify(members, never()).findByEmailIn(anyCollection());
    }

    @Test
    void referralFriendsAreCappedAt30() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        var many = LongStream.rangeClosed(100, 140).boxed().collect(java.util.stream.Collectors.toSet());
        when(referrals.findFriendIds(1L)).thenReturn(many);
        when(members.findAllById(any())).thenAnswer(i -> {
            Iterable<Long> asked = i.getArgument(0);
            var out = new java.util.ArrayList<MemberEntity>();
            asked.forEach(id -> out.add(m(id)));
            return out;
        });
        when(members.findById(1L)).thenReturn(Optional.of(m(1)));

        var ids = new FriendDirectory(members, referrals, noUnlinks()).friendIdsOf(1L);

        assertEquals(FriendDirectory.LIMIT, ids.size());
        assertEquals(140L, ids.get(0));
        assertFalse(ids.contains(110L), "오래된 추천 친구는 30명 밖으로 밀림");
    }

    @Test
    void memberWithoutReferralsHasNoFriends() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        when(referrals.findFriendIds(1L)).thenReturn(Set.of());
        when(members.findById(1L)).thenReturn(Optional.of(m(1)));

        assertTrue(new FriendDirectory(members, referrals, noUnlinks()).friendIdsOf(1L).isEmpty());
        verify(members, never()).findByEmailIn(anyCollection());
    }

    @Test
    void demoMembersSeeEachOtherButNotThemselves() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        when(referrals.findFriendIds(11L)).thenReturn(Set.of());
        when(members.findById(11L)).thenReturn(Optional.of(demo(11, 1)));
        when(members.findByEmailIn(anyCollection())).thenReturn(List.of(demo(11, 1), demo(12, 2), demo(13, 3)));

        assertEquals(List.of(12L, 13L), new FriendDirectory(members, referrals, noUnlinks()).friendIdsOf(11L));
    }

    @Test
    void unlinkedReferralFriendIsLeftOutAndDoesNotTakeASlot() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        var unlinks = mock(FriendUnlinkRepository.class);
        var many = LongStream.rangeClosed(100, 140).boxed().collect(java.util.stream.Collectors.toSet());
        when(referrals.findFriendIds(1L)).thenReturn(many);
        when(unlinks.findUnlinkedIds(1L)).thenReturn(List.of(140L, 139L));
        when(members.findAllById(any())).thenAnswer(i -> {
            Iterable<Long> asked = i.getArgument(0);
            var out = new java.util.ArrayList<MemberEntity>();
            asked.forEach(id -> out.add(m(id)));
            return out;
        });
        when(members.findById(1L)).thenReturn(Optional.of(m(1)));

        var ids = new FriendDirectory(members, referrals, unlinks).friendIdsOf(1L);

        assertEquals(FriendDirectory.LIMIT, ids.size(), "끊은 친구를 뺀 뒤 30명을 센다");
        assertFalse(ids.contains(140L));
        assertFalse(ids.contains(139L));
        assertEquals(138L, ids.get(0));
    }

    @Test
    void unlinkedDemoMemberIsLeftOut() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        var unlinks = mock(FriendUnlinkRepository.class);
        when(referrals.findFriendIds(11L)).thenReturn(Set.of());
        when(unlinks.findUnlinkedIds(11L)).thenReturn(List.of(12L));
        when(members.findById(11L)).thenReturn(Optional.of(demo(11, 1)));
        when(members.findByEmailIn(anyCollection())).thenReturn(List.of(demo(11, 1), demo(12, 2), demo(13, 3)));

        assertEquals(List.of(13L), new FriendDirectory(members, referrals, unlinks).friendIdsOf(11L));
    }

    @Test
    void areFriendsIsFalseAfterUnlinkEvenWithReferral() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        var unlinks = mock(FriendUnlinkRepository.class);
        when(referrals.findFriendIds(1L)).thenReturn(Set.of(2L, 3L));
        when(unlinks.isUnlinked(1L, 2L)).thenReturn(true);
        when(members.findById(3L)).thenReturn(Optional.of(m(3)));
        var dir = new FriendDirectory(members, referrals, unlinks);

        assertFalse(dir.areFriends(1L, 2L), "끊은 쌍");
        assertTrue(dir.areFriends(1L, 3L), "끊지 않은 추천 친구");
        assertFalse(dir.areFriends(1L, 1L), "나 자신");
        assertFalse(dir.areFriends(1L, 9L), "모르는 회원");
        var gone = m(4); gone.changeStatus(com.example.timetoeat.domain.member.entity.MemberStatus.WITHDRAWN, java.time.LocalDateTime.now());
        when(referrals.findFriendIds(1L)).thenReturn(Set.of(2L, 3L, 4L));
        when(members.findById(4L)).thenReturn(Optional.of(gone));
        assertFalse(dir.areFriends(1L, 4L), "탈퇴한 추천 친구");
    }

    @Test
    void missingMemberDoesNotTakeASlot() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        var many = LongStream.rangeClosed(100, 130).boxed().collect(java.util.stream.Collectors.toSet()); // 31명
        when(referrals.findFriendIds(1L)).thenReturn(many);
        when(members.findAllById(any())).thenAnswer(i -> {
            Iterable<Long> asked = i.getArgument(0);
            var out = new java.util.ArrayList<MemberEntity>();
            asked.forEach(id -> { if (id != 130L) out.add(m(id)); }); // 130은 없는 회원
            return out;
        });
        when(members.findById(1L)).thenReturn(Optional.of(m(1)));

        var ids = new FriendDirectory(members, referrals, noUnlinks()).friendIdsOf(1L);
        assertEquals(FriendDirectory.LIMIT, ids.size());
        assertEquals(129L, ids.get(0));
        assertTrue(ids.contains(100L), "없는 회원 대신 다음 친구가 들어온다");
    }

    @Test
    void areFriendsIsExactBeyondThe30Cap() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        var many = LongStream.rangeClosed(100, 140).boxed().collect(java.util.stream.Collectors.toSet());
        when(referrals.findFriendIds(1L)).thenReturn(many);
        when(referrals.findFriendIds(2L)).thenReturn(Set.of());
        when(members.findById(1L)).thenReturn(Optional.of(m(1)));
        when(members.findById(2L)).thenReturn(Optional.of(m(2)));
        when(members.findById(110L)).thenReturn(Optional.of(m(110))); // 상대가 활동 중인 회원이어야 친구(#333)
        var dir = new FriendDirectory(members, referrals, noUnlinks());

        assertTrue(dir.areFriends(1L, 110L), "30명 목록 밖의 오래된 친구도 친구다");
        assertFalse(dir.areFriends(1L, 2L));
        assertFalse(dir.areFriends(1L, 1L), "자기 자신은 친구가 아니다");
        assertFalse(dir.areFriends(null, 1L));
    }

    @Test
    void demoMembersAreFriendsOfEachOtherOnly() {
        var members = mock(MemberJpaRepository.class);
        var referrals = mock(ReferralCodeRepository.class);
        when(referrals.findFriendIds(any())).thenReturn(Set.of());
        when(members.findById(11L)).thenReturn(Optional.of(demo(11, 1)));
        when(members.findById(12L)).thenReturn(Optional.of(demo(12, 2)));
        when(members.findById(3L)).thenReturn(Optional.of(m(3)));
        var dir = new FriendDirectory(members, referrals, noUnlinks());

        assertTrue(dir.areFriends(11L, 12L));
        assertFalse(dir.areFriends(11L, 3L));
    }
}
