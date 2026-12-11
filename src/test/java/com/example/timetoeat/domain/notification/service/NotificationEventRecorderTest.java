package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.InvitationMatchingResult;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.event.InvitationAcceptedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationRejectedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents;
import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.event.PostClosedEvent;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** §14.2 이벤트 → 알림 변환: 수신자·문구·이동 경로·dedupKey, 매칭 완료 전원 알림, 실패는 리스너로 올림. */
class NotificationEventRecorderTest {
    private static final LocalDateTime EXPIRED = LocalDateTime.of(2026, 11, 28, 13, 0);

    private NotificationCommandService notifications;
    private MemberJpaRepository members;
    private LoadParticipation participation;
    private NotificationEventRecorder recorder;
    private NotificationTriggerRecorder triggers;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationCommandService.class);
        members = mock(MemberJpaRepository.class);
        participation = mock(LoadParticipation.class);
        triggers = mock(NotificationTriggerRecorder.class);
        recorder = new NotificationEventRecorder(notifications, new MemberNames(members), participation, triggers);
        when(members.findById(1L)).thenReturn(Optional.of(MemberEntity.builder().id(1L).username("가람").build()));
        when(members.findById(2L)).thenReturn(Optional.of(MemberEntity.builder().id(2L).username("나래").build()));
    }

    private static Invitation invitation(InvitationStatus status) {
        return Invitation.withId(new InvitationId(7L), new MemberId(1L), new MemberId(2L), "밥 먹자", status, EXPIRED.minusDays(1));
    }

    private static Post post(String location) {
        return Post.withId(PostId.of(9L), new MemberId(1L), 3, Status.CLOSED, EXPIRED.minusHours(2), EXPIRED,
                EXPIRED.plusDays(1), location, "점심", null);
    }

    @Test
    void invitationSentGoesToInviteeWithInviterName() {
        recorder.record(new InvitationSentEvent(invitation(InvitationStatus.PENDING)));
        var newer = org.mockito.ArgumentCaptor.forClass(java.util.function.Predicate.class);
        verify(notifications).notifyOrRepoint(eq(2L), eq(NotificationType.INVITATION_SENT), eq("식사 초대가 도착했어요"),
                eq("가람님이 함께 밥 먹자고 초대했어요."), eq("/read-invitation/7"),
                eq("INVITATION_SENT:1:2:" + EXPIRED.minusDays(1).truncatedTo(java.time.temporal.ChronoUnit.HOURS)), newer.capture());
        // 합칠 때 남은 알림이 더 옛 초대장을 가리킬 때만 이번 초대장으로 바꾼다(#502)
        assertTrue(newer.getValue().test("/read-invitation/6"));
        assertFalse(newer.getValue().test("/read-invitation/7"));
        assertFalse(newer.getValue().test("/read-invitation/8"));
        assertTrue(newer.getValue().test("/somewhere"));
    }

    @Test
    void invitationIdIsReadFromTheUrl() {
        assertEquals(42L, NotificationEventRecorder.invitationIdOf("/read-invitation/42"));
        assertEquals(0L, NotificationEventRecorder.invitationIdOf("/read-invitation/abc"));
        assertEquals(0L, NotificationEventRecorder.invitationIdOf(null));
    }

    @Test
    void acceptedGoesToInviterAndLinksToWaitingRoom() {
        var inv = invitation(InvitationStatus.APPROVED);
        recorder.record(new InvitationAcceptedEvent(new InvitationMatchingResult(inv, inv.invitationId(),
                List.of(new MemberId(1L), new MemberId(2L)))));
        verify(notifications).notify(1L, NotificationType.INVITATION_ACCEPTED, "초대를 수락했어요",
                "나래님이 초대를 수락했어요. 약속을 조율해 보세요.", "/invitation/waiting/7", "INVITATION_ACCEPTED:7");
    }

    @Test
    void rejectedGoesToInviter() {
        recorder.record(new InvitationRejectedEvent(invitation(InvitationStatus.REJECTED)));
        verify(notifications).notify(1L, NotificationType.INVITATION_REJECTED, "초대가 거절됐어요",
                "나래님이 이번 초대는 어렵다고 했어요.", "/matching?tab=invitation", "INVITATION_REJECTED:7");
    }

    @Test
    void unknownMemberNameFallsBackToFriend() {
        when(members.findById(1L)).thenReturn(Optional.empty());
        recorder.record(new InvitationSentEvent(invitation(InvitationStatus.PENDING)));
        verify(notifications).notifyOrRepoint(eq(2L), any(), any(), eq("친구님이 함께 밥 먹자고 초대했어요."), any(), any(), any());
    }

    @Test
    void closedCompletedExpiredAllNotifyOwnerAndEveryParticipantOnce() {
        Set<MemberId> joined = new LinkedHashSet<>(List.of(new MemberId(2L), new MemberId(3L), new MemberId(1L)));
        when(participation.getParticipationByPostId(PostId.of(9L))).thenReturn(new Participation(PostId.of(9L), joined));
        for (var event : List.of(new PostClosedEvent(post("강남역")), new PostCompletedEvent(post("강남역")), new PostExpiredEvent(post("강남역")))) {
            clearInvocations(notifications);
            recorder.record(event);
            for (long id : new long[]{1L, 2L, 3L})
                verify(notifications).notify(id, NotificationType.MATCHING_COMPLETED, "밥약 매칭이 완료됐어요",
                        "강남역 밥약 대기실에 입장해 약속을 조율해 보세요.", "/announcement/waiting/9",
                        "MATCHING_COMPLETED:9:" + EXPIRED + ":" + id);
            verify(notifications, times(3)).notify(anyLong(), any(), any(), any(), any(), any());
        }
    }

    @Test
    void nullLocationHasNoLeadingSpace() {
        when(participation.getParticipationByPostId(any())).thenReturn(new Participation(PostId.of(9L), Set.of(new MemberId(2L))));
        recorder.record(new PostClosedEvent(post(null)));
        verify(notifications, atLeastOnce()).notify(anyLong(), any(), any(), eq("밥약 대기실에 입장해 약속을 조율해 보세요."), any(), any());
    }

    @Test
    void closedPostWithoutParticipantsNotifiesNobody() {
        when(participation.getParticipationByPostId(any())).thenReturn(Participation.empty(PostId.of(9L)));
        recorder.record(new PostClosedEvent(post("강남역")));
        verifyNoInteractions(notifications);
    }

    @Test
    void expiredWithoutParticipantsTellsOnlyTheOwner() {
        // #501: 카드만 사라지고 아무 알림이 없었다. 작성자에게 함께할 사람을 찾지 못했다고 알린다
        when(participation.getParticipationByPostId(any())).thenReturn(Participation.empty(PostId.of(9L)));
        recorder.record(new PostExpiredEvent(post("강남역")));
        verify(notifications).notify(1L, NotificationType.ANNOUNCEMENT_EXPIRED, "함께할 사람을 찾지 못했어요",
                "강남역 공고 모집 시간이 끝났어요. 시간을 바꿔 새 공고를 올려 보세요.", "/matching?tab=announcement",
                "ANNOUNCEMENT_EXPIRED:9:" + EXPIRED);
        verifyNoMoreInteractions(notifications);
        assertEquals(com.example.timetoeat.domain.notification.entity.NotificationGroup.MEAL,
                NotificationType.ANNOUNCEMENT_EXPIRED.group(), "밥약 알림 묶음을 끄면 함께 꺼진다");
    }

    @Test
    void expiredWithoutParticipantsMentionsClosedRequests() {
        // 승인하지 않은 신청이 만료로 닫혔으면 작성자도 그 사실을 안다(#501)
        when(participation.getParticipationByPostId(any())).thenReturn(Participation.empty(PostId.of(9L)));
        recorder.record(new PostExpiredEvent(post("강남역"), 2));
        verify(notifications).notify(1L, NotificationType.ANNOUNCEMENT_EXPIRED, "함께할 사람을 찾지 못했어요",
                "강남역 공고 모집 시간이 끝났어요. 승인하지 않은 신청 2건은 마감됐어요.", "/matching?tab=announcement",
                "ANNOUNCEMENT_EXPIRED:9:" + EXPIRED);
        // 이 필드 전에 큐에 들어간 메시지(null)는 0건으로 본다
        clearInvocations(notifications);
        recorder.record(new PostExpiredEvent(post("강남역"), null));
        verify(notifications).notify(eq(1L), any(), any(),
                eq("강남역 공고 모집 시간이 끝났어요. 시간을 바꿔 새 공고를 올려 보세요."), any(), any());
    }

    @Test
    void expiredWithoutParticipantsAndLocationHasNoLeadingSpace() {
        when(participation.getParticipationByPostId(any())).thenReturn(Participation.empty(PostId.of(9L)));
        recorder.record(new PostExpiredEvent(post(null)));
        verify(notifications).notify(eq(1L), eq(NotificationType.ANNOUNCEMENT_EXPIRED), any(),
                eq("공고 모집 시간이 끝났어요. 시간을 바꿔 새 공고를 올려 보세요."), any(), any());
    }

    @Test
    void failureGoesUpSoTheListenerRetriesIt() {
        // 삼키면 메시지가 정상 처리로 끝나 알림이 사라진다(#236). 무한 재전달은 리스너 설정(재시도 5번 → dead-letter)이 막는다
        when(participation.getParticipationByPostId(any())).thenThrow(new IllegalStateException("db down"));
        assertThrows(IllegalStateException.class, () -> recorder.record(new PostClosedEvent(post("강남역"))));
        doThrow(new RuntimeException("x")).when(notifications).notifyOrRepoint(any(), any(), any(), any(), any(), any(), any());
        assertThrows(RuntimeException.class, () -> recorder.record(new InvitationSentEvent(invitation(InvitationStatus.PENDING))));
    }

    @Test
    void durableNoticesGoToTheSameRecorderAsBefore() {
        // 약속 확정·취소, 공고 취소는 큐로 와도 예전 메모리 경로와 같은 메서드가 만든다(같은 문구·같은 dedup 키, #564)
        var confirmed = new NotificationEvents.MeetingConfirmed(NotificationEvents.RoomKind.INVITATION, 5L);
        var cancelled = new NotificationEvents.MeetingCancelled(NotificationEvents.RoomKind.ANNOUNCEMENT, 9L, 1L, false, List.of(1L, 2L), "비가 와요");
        var canceled = new NotificationEvents.AnnouncementCanceled(9L, 1L, List.of(2L, 3L), "강남역");
        recorder.record(confirmed);
        recorder.record(cancelled);
        recorder.record(canceled);
        verify(triggers).onConfirmed(confirmed);
        verify(triggers).onCancelled(cancelled);
        verify(triggers).onAnnouncementCanceled(canceled);
        verifyNoInteractions(notifications);
    }

    @Test
    void durableNoticeFailureGoesUpToo() {
        doThrow(new IllegalStateException("db down")).when(triggers).onCancelled(any());
        assertThrows(IllegalStateException.class, () -> recorder.record(
                new NotificationEvents.MeetingCancelled(NotificationEvents.RoomKind.INVITATION, 5L, 1L, false, List.of(1L, 2L))));
    }
}
