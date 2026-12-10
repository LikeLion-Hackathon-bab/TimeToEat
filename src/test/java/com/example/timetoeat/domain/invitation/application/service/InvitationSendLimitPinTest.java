package com.example.timetoeat.domain.invitation.application.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitation;
import com.example.timetoeat.domain.invitation.application.port.out.PublishEventPort;
import com.example.timetoeat.domain.invitation.application.port.out.SaveInvitation;
import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.invitation.group.GroupInvitationService;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 초대 보내기 전 확인(마감 정리 → 대기 중 초대 → 같은 친구 24시간 5번 제한)을 1:1 초대와 그룹 초대에서 고정한다.
 * 두 곳의 확인을 한 곳으로 모아도(#574) 순서·오류 code·상태가 그대로인지 본다.
 */
class InvitationSendLimitPinTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final MemberId INVITER = new MemberId(1L);

    private final Clock clock = Clock.fixed(NOW.atZone(KST).toInstant(), KST);
    private final LoadInvitation load = mock(LoadInvitation.class);
    private final SaveInvitation save = mock(SaveInvitation.class);
    private final PublishEventPort publish = mock(PublishEventPort.class);
    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final GroupInvitationStore store = mock(GroupInvitationStore.class);

    {
        when(friends.friendIdsOf(1L)).thenReturn(List.of(2L, 3L));
        when(save.save(any())).thenAnswer(i -> {
            Invitation in = i.getArgument(0);
            return new Invitation(new InvitationId(100L), in.inviterId(), in.inviteeId(), in.message(),
                    InvitationStatus.PENDING, NOW);
        });
    }

    private void sendOne(long invitee) {
        new InvitationCommandService(save, load, publish, friends, null, clock, 24)
                .sendInvitation(INVITER, new SendInvitationCommand(new MemberId(invitee), "밥"));
    }

    private void sendGroup(long... invitees) {
        new GroupInvitationService(store, mock(InvitationRepository.class), load, save, publish, friends,
                null, null, null, null, clock, 24, null)
                .send(INVITER, java.util.Arrays.stream(invitees).boxed().toList(), "밥", null);
    }

    private static void assertError(String code, int status, Runnable call) {
        var e = assertThrows(CustomException.class, call::run);
        assertEquals(code, e.getBaseError().getCode());
        assertEquals(status, e.getBaseError().getHttpStatus().value());
    }

    // ---------- 1:1 초대

    @Test
    void oneToOne_fifthInviteWithin24HoursIsAllowed() {
        when(load.countSentSince(eq(INVITER), eq(new MemberId(2L)), any())).thenReturn(4L);
        sendOne(2);
        verify(save).save(any());
        verify(load).countSentSince(INVITER, new MemberId(2L), NOW.minusHours(24));
    }

    @Test
    void oneToOne_sixthInviteIsTooMany() {
        when(load.countSentSince(any(), any(), any())).thenReturn(5L);
        assertError("INVITATION_TOO_MANY", 429, () -> sendOne(2));
        verifyNoInteractions(save, publish);
    }

    @Test
    void oneToOne_pendingInviteIsCheckedAfterExpiringDueOnesAndBeforeTheLimit() {
        when(load.existsPending(INVITER, new MemberId(2L))).thenReturn(true);
        when(load.countSentSince(any(), any(), any())).thenReturn(5L);
        assertError("INVITATION_ALREADY_PENDING", 409, () -> sendOne(2));
        InOrder order = inOrder(load);
        order.verify(load).lockPair(INVITER, new MemberId(2L));
        order.verify(load).expireDuePair(INVITER, new MemberId(2L), NOW);
        order.verify(load).existsPending(INVITER, new MemberId(2L));
        verify(load, never()).countSentSince(any(), any(), any());
    }

    @Test
    void oneToOne_limitIsCheckedBeforeFriendship() {
        when(load.countSentSince(any(), any(), any())).thenReturn(5L);
        assertError("INVITATION_TOO_MANY", 429, () -> sendOne(9));
    }

    // ---------- 그룹 초대

    @Test
    void group_fifthInviteToEachFriendIsAllowed() {
        when(load.countSentSince(any(), any(), any())).thenReturn(4L);
        sendGroup(2, 3);
        verify(store).insert(eq(1L), eq("밥"), isNull(), eq(NOW), eq(NOW.plusHours(24)));
        verify(save, times(2)).save(any());
        verify(load).countSentSince(INVITER, new MemberId(2L), NOW.minusHours(24));
        verify(load).countSentSince(INVITER, new MemberId(3L), NOW.minusHours(24));
    }

    @Test
    void group_oneFriendOverTheLimitStopsTheWholeGroup() {
        when(load.countSentSince(eq(INVITER), eq(new MemberId(2L)), any())).thenReturn(0L);
        when(load.countSentSince(eq(INVITER), eq(new MemberId(3L)), any())).thenReturn(5L);
        assertError("INVITATION_TOO_MANY", 429, () -> sendGroup(2, 3));
        verify(store, never()).insert(anyLong(), any(), any(), any(), any());
        verifyNoInteractions(save, publish);
    }

    @Test
    void group_pendingInviteIsCheckedAfterExpiringDueOnes() {
        when(load.existsPending(INVITER, new MemberId(3L))).thenReturn(true);
        assertError("INVITATION_ALREADY_PENDING", 409, () -> sendGroup(2, 3));
        InOrder order = inOrder(load);
        order.verify(load).expireDuePair(INVITER, new MemberId(3L), NOW);
        order.verify(load).existsPending(INVITER, new MemberId(3L));
        verify(load, never()).countSentSince(eq(INVITER), eq(new MemberId(3L)), any());
        verify(store, never()).insert(anyLong(), any(), any(), any(), any());
    }

    @Test
    void group_friendshipIsCheckedBeforeTheLimit() {
        when(load.countSentSince(any(), any(), any())).thenReturn(5L);
        assertError("INVITATION_NOT_FRIEND", 400, () -> sendGroup(2, 9));
        verify(load, never()).countSentSince(any(), any(), any());
    }
}
