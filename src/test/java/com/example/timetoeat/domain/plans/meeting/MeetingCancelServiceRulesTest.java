package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore.Group;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.plans.meeting.MeetingCancelService.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static com.example.timetoeat.domain.plans.meeting.MeetingTestFixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 확정된 밥약 취소·빠지기의 거절 규칙(#331, #441). 통합 시험(MeetingCancelIT 등)과 같은 규칙을 DB 없이 본다. */
class MeetingCancelServiceRulesTest {
    private static final long OWNER = 1L, GUEST = 2L, OTHER = 9L, POST = 10L, INV = 20L, GROUP = 30L;
    private static final String PAST = "이미 지난 약속은 취소하거나 빠질 수 없어요.";
    private static final String NOT_FOUND = "밥약을 찾을 수 없어요.";

    private final PostRepository posts = mock(PostRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final MeetingRepository meetings = mock(MeetingRepository.class);
    private final InvitationRepository invitations = mock(InvitationRepository.class);
    private final ConfirmedInvitationRepository invitationResults = mock(ConfirmedInvitationRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final GroupInvitationStore groups = mock(GroupInvitationStore.class);
    private final MeetingCancelService service = new MeetingCancelService(posts, participations, meetings, invitations,
            invitationResults, events, CLOCK, groups);

    private void announcement(LocalDateTime meetingAt, boolean cancelled) {
        var post = post(OWNER, Status.COMPLETED, meetingAt);
        when(posts.findForUpdate(POST)).thenReturn(Optional.of(post));
        doReturn(List.of(participation(1, GUEST))).when(participations).findAllByPostId(POST);
        when(meetings.findById(POST)).thenReturn(Optional.of(meeting(cancelled)));
    }

    private void group(LocalDateTime meetingAt, boolean cancelled) {
        var g = new Group(GROUP, OWNER, "밥", GroupInvitationStore.CONFIRMED, null, NOW.minusDays(2), NOW.minusDays(1), NOW.minusDays(1));
        when(groups.lock(GROUP)).thenReturn(Optional.of(g));
        when(groups.roster(g)).thenReturn(List.of(OWNER, GUEST, 3L));
        when(groups.result(GROUP)).thenReturn(Optional.of(new GroupInvitationStore.Result(meetingAt, "역", "식당",
                cancelled ? "CANCELLED" : "CONFIRMED")));
    }

    @Test
    void notLoggedInIs401Everywhere() {
        assertStatus(401, null, () -> service.cancelAnnouncement(null, POST));
        assertStatus(401, null, () -> service.leaveAnnouncement(null, POST));
        assertStatus(401, null, () -> service.cancelInvitation(null, INV));
        assertStatus(401, null, () -> service.cancelInvitationGroup(null, GROUP));
        assertStatus(401, null, () -> service.leaveInvitationGroup(null, GROUP));
    }

    // ---------- 공고 밥약

    @Test
    void announcementStrangerIs404() {
        announcement(NOW.plusHours(1), false);
        assertStatus(404, NOT_FOUND, () -> service.cancelAnnouncement(OTHER, POST));
        assertStatus(404, NOT_FOUND, () -> service.leaveAnnouncement(OTHER, POST));
    }

    @Test
    void announcementWithoutConfirmedMeetingIs404() {
        announcement(NOW.plusHours(1), false);
        when(meetings.findById(POST)).thenReturn(Optional.empty());
        assertStatus(404, NOT_FOUND, () -> service.cancelAnnouncement(OWNER, POST));
    }

    @Test
    void onlyTheAuthorCancelsAnnouncement() {
        announcement(NOW.plusHours(1), false);
        assertStatus(403, "공고를 올린 사람만 약속을 취소할 수 있어요.", () -> service.cancelAnnouncement(GUEST, POST));
        verifyNoInteractions(events);
    }

    @Test
    void cancellingAnAlreadyCancelledAnnouncementIsANoOp() {
        announcement(NOW.minusDays(1), true); // 지난 약속이어도 이미 취소됐으면 같은 결과(재전송 안전)
        assertEquals(Outcome.CANCELLED, service.cancelAnnouncement(OWNER, POST));
        verifyNoInteractions(events);
    }

    @Test
    void pastAnnouncementCannotBeCancelledAndMeetingTimeItselfCountsAsPast() {
        announcement(NOW.minusMinutes(1), false);
        assertStatus(409, PAST, () -> service.cancelAnnouncement(OWNER, POST));
        announcement(NOW, false);
        assertStatus(409, PAST, () -> service.cancelAnnouncement(OWNER, POST));
        verifyNoInteractions(events);
    }

    @Test
    void upcomingAnnouncementIsCancelledByTheAuthor() {
        announcement(NOW.plusMinutes(1), false);
        assertEquals(Outcome.CANCELLED, service.cancelAnnouncement(OWNER, POST));
        verify(events).publishEvent(any(Object.class));
    }

    @Test
    void authorCannotLeaveAnnouncement() {
        announcement(NOW.plusHours(1), false);
        assertStatus(409, "공고를 올린 사람은 빠질 수 없어요. 약속을 취소해 주세요.", () -> service.leaveAnnouncement(OWNER, POST));
        verify(participations, never()).deleteByPostAndMember(anyLong(), anyLong());
    }

    @Test
    void leavingCancelledOrPastAnnouncementIs409() {
        announcement(NOW.plusHours(1), true);
        assertStatus(409, "이미 취소된 약속이에요.", () -> service.leaveAnnouncement(GUEST, POST));
        announcement(NOW.minusHours(1), false);
        assertStatus(409, PAST, () -> service.leaveAnnouncement(GUEST, POST));
        verify(participations, never()).deleteByPostAndMember(anyLong(), anyLong());
    }

    // ---------- 초대 밥약

    @Test
    void invitationStrangerIs404() {
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.APPROVED))).when(invitations).findForUpdate(INV);
        assertStatus(404, NOT_FOUND, () -> service.cancelInvitation(OTHER, INV));
    }

    @Test
    void pastInvitationMeetingCannotBeCancelledButCancelledOneIsANoOp() {
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.APPROVED))).when(invitations).findForUpdate(INV);
        var past = invitationMeeting(false, NOW.minusMinutes(1));
        when(invitationResults.findById(INV)).thenReturn(Optional.of(past));
        assertStatus(409, PAST, () -> service.cancelInvitation(GUEST, INV));

        var cancelled = invitationMeeting(true, NOW.minusMinutes(1));
        when(invitationResults.findById(INV)).thenReturn(Optional.of(cancelled));
        assertEquals(Outcome.CANCELLED, service.cancelInvitation(GUEST, INV));
        verifyNoInteractions(events);
    }

    // ---------- 그룹 초대 밥약

    @Test
    void onlyTheInviterCancelsGroupMeeting() {
        group(NOW.plusHours(1), false);
        assertStatus(403, "초대를 보낸 사람만 약속을 취소할 수 있어요.", () -> service.cancelInvitationGroup(GUEST, GROUP));
        assertStatus(404, NOT_FOUND, () -> service.cancelInvitationGroup(OTHER, GROUP));
        verify(groups, never()).cancelMeeting(anyLong(), anyLong(), any(), any());
    }

    @Test
    void pastGroupMeetingCannotBeCancelled() {
        group(NOW.minusMinutes(1), false);
        assertStatus(409, PAST, () -> service.cancelInvitationGroup(OWNER, GROUP));
    }

    @Test
    void inviterCannotLeaveGroupAndCancelledGroupCannotBeLeft() {
        group(NOW.plusHours(1), false);
        assertStatus(409, "초대를 보낸 사람은 빠질 수 없어요. 약속을 취소해 주세요.", () -> service.leaveInvitationGroup(OWNER, GROUP));
        group(NOW.plusHours(1), true);
        assertStatus(409, "이미 취소된 약속이에요.", () -> service.leaveInvitationGroup(GUEST, GROUP));
        verify(groups, never()).moveInvitation(anyLong(), any(), any());
    }
}
