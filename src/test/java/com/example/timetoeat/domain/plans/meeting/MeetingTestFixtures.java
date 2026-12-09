package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** plans 단위 시험 공용: 고정 시계와 목 엔티티. */
final class MeetingTestFixtures {
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    static final Clock CLOCK = Clock.fixed(NOW.atZone(KST).toInstant(), KST);

    private MeetingTestFixtures() {
    }

    static MemberEntity member(long id) {
        return MemberEntity.builder().id(id).username("m" + id).build();
    }

    static PostEntity post(long ownerId, Status status, LocalDateTime meetingAt) {
        PostEntity p = mock(PostEntity.class);
        var owner = member(ownerId);
        when(p.getMember()).thenReturn(owner);
        when(p.getStatus()).thenReturn(status);
        when(p.getMeetingAt()).thenReturn(meetingAt);
        return p;
    }

    static ParticipationEntity participation(long id, long memberId) {
        ParticipationEntity p = mock(ParticipationEntity.class);
        var m = member(memberId);
        when(p.getId()).thenReturn(id);
        when(p.getMember()).thenReturn(m);
        return p;
    }

    static InvitationEntity invitation(long inviterId, long inviteeId, InvitationStatus status) {
        InvitationEntity inv = mock(InvitationEntity.class);
        var inviter = member(inviterId);
        var invitee = member(inviteeId);
        when(inv.getInviter()).thenReturn(inviter);
        when(inv.getInvitee()).thenReturn(invitee);
        when(inv.getStatus()).thenReturn(status);
        return inv;
    }

    static ConfirmedMeeting meeting(boolean cancelled) {
        var m = new ConfirmedMeeting();
        if (cancelled) m.cancel(1L, MeetingStatus.CancelReason.BY_MEMBER, NOW.minusDays(1));
        return m;
    }

    static ConfirmedInvitationMeeting invitationMeeting(boolean cancelled, LocalDateTime meetingAt) {
        ConfirmedInvitationMeeting m = mock(ConfirmedInvitationMeeting.class);
        when(m.isCancelled()).thenReturn(cancelled);
        when(m.getMeetingAt()).thenReturn(meetingAt);
        return m;
    }

    /** 응답 상태와 문구를 함께 본다. */
    static void assertStatus(int status, String reason, Runnable call) {
        var e = assertThrows(ResponseStatusException.class, call::run);
        assertEquals(status, e.getStatusCode().value());
        if (reason != null) assertEquals(reason, e.getReason());
    }
}
