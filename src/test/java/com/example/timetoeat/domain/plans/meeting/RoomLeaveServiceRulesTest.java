package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.participation.request.JoinRequestRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.plans.meeting.RoomLeaveService.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;

import static com.example.timetoeat.domain.plans.meeting.MeetingTestFixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 대기실 "매칭 취소하기"(F46/D13)의 거절 규칙. 확정 전 대기실에서만 나갈 수 있다. */
class RoomLeaveServiceRulesTest {
    private static final long OWNER = 1L, GUEST = 2L, OTHER = 9L, POST = 10L, INV = 20L;

    private final PostRepository posts = mock(PostRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final MeetingRepository meetings = mock(MeetingRepository.class);
    private final InvitationRepository invitations = mock(InvitationRepository.class);
    private final ConfirmedInvitationRepository invitationResults = mock(ConfirmedInvitationRepository.class);
    private final MatchingPostService socket = mock(MatchingPostService.class);
    private final JoinRequestRepository joinRequests = mock(JoinRequestRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PostAuthors authors = mock(PostAuthors.class);
    private final RoomLeaveService service = new RoomLeaveService(posts, participations, meetings, invitations,
            invitationResults, socket, CLOCK, joinRequests, events, mock(MemberJpaRepository.class), authors,
            new TransactionTemplate(mock(PlatformTransactionManager.class)));

    private void post(Status status) {
        var p = MeetingTestFixtures.post(OWNER, status, NOW.plusHours(3));
        when(authors.of(POST)).thenReturn(Optional.of(OWNER));
        when(posts.findForUpdate(POST)).thenReturn(Optional.of(p));
    }

    @Test
    void notLoggedInIs401() {
        assertStatus(401, null, () -> service.leaveAnnouncement(null, POST));
        assertStatus(401, null, () -> service.cancelInvitation(null, INV));
    }

    @Test
    void missingPostIs404() {
        assertStatus(404, "공고를 찾을 수 없습니다.", () -> service.leaveAnnouncement(GUEST, POST));
    }

    @Test
    void authorCannotLeave() {
        post(Status.CLOSED);
        assertStatus(409, "작성자는 참여를 취소할 수 없습니다.", () -> service.leaveAnnouncement(OWNER, POST));
        verify(participations, never()).deleteByPostAndMember(anyLong(), anyLong());
    }

    @Test
    void confirmedMeetingCannotBeLeftHere() {
        post(Status.COMPLETED);
        assertStatus(409, "이미 확정된 밥약입니다.", () -> service.leaveAnnouncement(GUEST, POST));
        post(Status.CLOSED);
        when(meetings.existsById(POST)).thenReturn(true); // 상태가 아직 CLOSED 여도 결과가 저장됐으면 확정
        assertStatus(409, "이미 확정된 밥약입니다.", () -> service.leaveAnnouncement(GUEST, POST));
        verify(participations, never()).deleteByPostAndMember(anyLong(), anyLong());
    }

    @Test
    void cancelledPostIs409() {
        post(Status.CANCELED);
        assertStatus(409, "취소된 공고입니다.", () -> service.leaveAnnouncement(GUEST, POST));
    }

    @Test
    void notParticipatingIs404ButPendingRequestIsWithdrawn() {
        post(Status.OPEN);
        when(participations.deleteByPostAndMember(POST, OTHER)).thenReturn(0);
        assertStatus(404, "참여 중인 공고가 아닙니다.", () -> service.leaveAnnouncement(OTHER, POST));

        when(joinRequests.deletePending(POST, OTHER)).thenReturn(1);
        assertEquals(Outcome.LEFT, service.leaveAnnouncement(OTHER, POST));
        verifyNoInteractions(events, socket);
    }

    @Test
    void leavingAnOpenPostOnlyFreesASeat() {
        post(Status.OPEN);
        when(participations.deleteByPostAndMember(POST, GUEST)).thenReturn(1);
        assertEquals(Outcome.LEFT, service.leaveAnnouncement(GUEST, POST));
        verify(events).publishEvent(any(Object.class)); // 빈자리 알림
        verifyNoInteractions(socket); // 모집 중이라 대기실이 아직 없다
    }

    @Test
    void invitationStrangerIs404() {
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.APPROVED))).when(invitations).findForUpdate(INV);
        assertStatus(404, "초대를 찾을 수 없습니다.", () -> service.cancelInvitation(OTHER, INV));
    }

    @Test
    void alreadyCancelledInvitationIsANoOp() {
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.CANCELLED))).when(invitations).findForUpdate(INV);
        service.cancelInvitation(GUEST, INV);
        verify(invitations, never()).cancelApproved(anyLong());
    }

    @Test
    void onlyApprovedAndUnconfirmedInvitationCanBeCancelled() {
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.PENDING))).when(invitations).findForUpdate(INV);
        assertStatus(409, "수락된 초대만 취소할 수 있습니다.", () -> service.cancelInvitation(GUEST, INV));

        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.APPROVED))).when(invitations).findForUpdate(INV);
        when(invitationResults.existsById(INV)).thenReturn(true);
        assertStatus(409, "이미 확정된 초대입니다.", () -> service.cancelInvitation(OWNER, INV));
        verify(invitations, never()).cancelApproved(anyLong());
    }
}
