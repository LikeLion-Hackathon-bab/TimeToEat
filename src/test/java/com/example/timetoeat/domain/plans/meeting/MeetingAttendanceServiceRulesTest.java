package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.domain.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static com.example.timetoeat.domain.plans.meeting.MeetingTestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 약속 참석 확인의 거절 규칙(#345): 취소된 약속, 약속 시각 전, 약속 뒤 24시간 지남, 명단 밖. */
class MeetingAttendanceServiceRulesTest {
    private static final long OWNER = 1L, GUEST = 2L, OTHER = 9L, POST = 10L, INV = 20L;

    private final MeetingRepository meetings = mock(MeetingRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final PostRepository posts = mock(PostRepository.class);
    private final InvitationRepository invitations = mock(InvitationRepository.class);
    private final ConfirmedInvitationRepository invitationResults = mock(ConfirmedInvitationRepository.class);
    private final MeetingAttendanceRepository attendance = mock(MeetingAttendanceRepository.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final MeetingAttendanceService service = new MeetingAttendanceService(meetings, participations, posts,
            invitations, invitationResults, attendance, CLOCK, tx, mock(GroupInvitationStore.class));

    @BeforeEach
    @SuppressWarnings("unchecked")
    void runCallbacksDirectly() {
        when(tx.execute(any())).thenAnswer(i -> ((TransactionCallback<Object>) i.getArgument(0)).doInTransaction(null));
        when(attendance.findByKindAndMeetingIdIn(any(), any())).thenReturn(List.of());
    }

    private void announcement(LocalDateTime meetingAt, boolean cancelled) {
        var post = post(OWNER, Status.COMPLETED, meetingAt);
        when(posts.findForUpdate(POST)).thenReturn(Optional.of(post));
        doReturn(List.of(participation(1, GUEST))).when(participations).findAllByPostId(POST);
        when(meetings.findById(POST)).thenReturn(Optional.of(meeting(cancelled)));
    }

    @Test
    void notLoggedInIs401() {
        assertStatus(401, null, () -> service.confirmAnnouncement(null, POST, true));
        assertStatus(401, null, () -> service.confirmInvitation(null, INV, true));
        assertStatus(401, null, () -> service.confirmInvitationGroup(null, 1L, true));
    }

    @Test
    void outsiderIs404() {
        announcement(NOW.minusHours(1), false);
        assertStatus(404, "밥약을 찾을 수 없어요.", () -> service.confirmAnnouncement(OTHER, POST, true));
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.APPROVED))).when(invitations).findForUpdate(INV);
        assertStatus(404, "밥약을 찾을 수 없어요.", () -> service.confirmInvitation(OTHER, INV, true));
        verify(attendance, never()).upsert(any(), anyLong(), anyLong(), anyBoolean(), any());
    }

    @Test
    void cancelledMeetingIs409() {
        announcement(NOW.minusHours(1), true);
        assertStatus(409, "취소된 약속은 참석을 확인할 수 없어요.", () -> service.confirmAnnouncement(GUEST, POST, true));
    }

    @Test
    void beforeMeetingTimeIs409() {
        announcement(NOW.plusSeconds(1), false);
        assertStatus(409, "약속 시간이 되면 참석을 확인할 수 있어요.", () -> service.confirmAnnouncement(GUEST, POST, true));
        verify(attendance, never()).upsert(any(), anyLong(), anyLong(), anyBoolean(), any());
    }

    @Test
    void moreThan24HoursAfterMeetingIs409() {
        announcement(NOW.minusHours(24).minusSeconds(1), false);
        assertStatus(409, "참석 확인 기간(약속 뒤 24시간)이 지났어요.", () -> service.confirmAnnouncement(GUEST, POST, false));
    }

    @Test
    void windowIncludesBothEnds() {
        announcement(NOW, false); // 약속 시각 그 순간
        assertEquals("ATTENDED", service.confirmAnnouncement(GUEST, POST, true).myAttendance());
        announcement(NOW.minusHours(24), false); // 정확히 24시간 뒤
        assertEquals("ABSENT", service.confirmAnnouncement(OWNER, POST, false).myAttendance());
        verify(attendance).upsert("ANNOUNCEMENT", POST, GUEST, true, NOW);
        verify(attendance).upsert("ANNOUNCEMENT", POST, OWNER, false, NOW);
    }

    @Test
    void invitationRulesUseTheConfirmedMeetingTime() {
        doReturn(Optional.of(invitation(OWNER, GUEST, InvitationStatus.APPROVED))).when(invitations).findForUpdate(INV);
        var later = invitationMeeting(false, NOW.plusHours(1));
        when(invitationResults.findById(INV)).thenReturn(Optional.of(later));
        assertStatus(409, "약속 시간이 되면 참석을 확인할 수 있어요.", () -> service.confirmInvitation(GUEST, INV, true));
    }

    @Test
    void lockFailuresAreRetriedUpToThreeTimes() {
        announcement(NOW.minusHours(1), false);
        when(posts.findForUpdate(POST)).thenThrow(new PessimisticLockingFailureException("deadlock"));
        assertThrows(PessimisticLockingFailureException.class, () -> service.confirmAnnouncement(GUEST, POST, true));
        verify(tx, times(3)).execute(any());
    }
}
