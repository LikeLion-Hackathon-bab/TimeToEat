package com.example.timetoeat.domain.plans.meeting;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 공고 약속과 초대 약속의 취소 상태가 같은 규칙으로 바뀌는지(결과 고정). */
class MeetingCancellationStateTest {
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 9, 11, 0);

    @Test
    void announcementMeetingStartsConfirmedAndRecordsWhoCancelledWhyAndWhen() {
        var meeting = new ConfirmedMeeting();
        assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
        assertThat(meeting.isCancelled()).isFalse();
        assertThat(meeting.getCancelledAt()).isNull();

        meeting.cancel(7L, MeetingStatus.CancelReason.TOO_FEW_MEMBERS, AT);

        assertThat(meeting.isCancelled()).isTrue();
        assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
        assertThat(meeting.getCancelledBy()).isEqualTo(7L);
        assertThat(meeting.getCancelReason()).isEqualTo(MeetingStatus.CancelReason.TOO_FEW_MEMBERS);
        assertThat(meeting.getCancelledAt()).isEqualTo(AT);
    }

    @Test
    void invitationMeetingFollowsTheSameRule() {
        var meeting = new ConfirmedInvitationMeeting();
        assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
        assertThat(meeting.isCancelled()).isFalse();

        meeting.cancel(3L, MeetingStatus.CancelReason.BY_MEMBER, AT);

        assertThat(meeting.isCancelled()).isTrue();
        assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
        assertThat(meeting.getCancelledBy()).isEqualTo(3L);
        assertThat(meeting.getCancelReason()).isEqualTo(MeetingStatus.CancelReason.BY_MEMBER);
        assertThat(meeting.getCancelledAt()).isEqualTo(AT);
    }
}
