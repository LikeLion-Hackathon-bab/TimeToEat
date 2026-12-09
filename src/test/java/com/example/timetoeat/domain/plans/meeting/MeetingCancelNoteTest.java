package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.service.MemberNames;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingCancelled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import com.example.timetoeat.domain.notification.service.NotificationCommandService;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** D-12: 약속을 취소한 사람이 고른 이유가 함께하는 사람의 취소 알림에 붙는다. 이유는 고른 목록에서만 받는다. */
class MeetingCancelNoteTest {

    @Test
    void 이유는_정해진_값만_받고_모르는_값은_이유_없음() {
        assertThat(CancelNote.parse("schedule")).isEqualTo(CancelNote.SCHEDULE);
        assertThat(CancelNote.parse(" HEALTH ")).isEqualTo(CancelNote.HEALTH);
        assertThat(CancelNote.parse("아무 말")).isNull();
        assertThat(CancelNote.parse("")).isNull();
        assertThat(CancelNote.parse(null)).isNull();
    }

    private String cancelledBody(String note) {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(startsWith("select meeting_at, restaurant from confirmed_invitation_group_meeting"), eq(5L)))
                .thenReturn(List.of(Map.of("meeting_at", LocalDateTime.of(2026, 12, 6, 12, 30), "restaurant", "김치찌개 식당")));
        when(jdbc.queryForList(startsWith("select inviter_id from invitation_group"), eq(Long.class), eq(5L))).thenReturn(List.of(1L));
        when(jdbc.queryForList(startsWith("select i.invitee_id"), eq(Long.class), eq(5L))).thenReturn(List.of(2L, 3L));
        var members = mock(MemberJpaRepository.class);
        var host = mock(MemberEntity.class);
        when(host.getUsername()).thenReturn("박서연");
        when(members.findById(1L)).thenReturn(Optional.of(host));
        var notifications = mock(NotificationCommandService.class);
        var recorder = new NotificationTriggerRecorder(notifications, new MemberNames(members), mock(ArticleTagRepository.class),
                mock(ArticleRepository.class), jdbc, Clock.systemDefaultZone());

        recorder.onCancelled(new MeetingCancelled(RoomKind.INVITATION_GROUP, 5L, 1L, false, List.of(1L, 2L, 3L), note));

        var body = ArgumentCaptor.forClass(String.class);
        // 취소한 사람을 뺀 두 사람에게만 간다
        verify(notifications, times(2)).notify(anyLong(), eq(NotificationType.MEETING_CANCELLED), anyString(), body.capture(), anyString(), anyString());
        verify(notifications, never()).notify(eq(1L), any(), anyString(), anyString(), anyString(), anyString());
        return body.getValue();
    }

    @Test
    void 고른_이유가_취소_알림_끝에_붙는다() {
        assertThat(cancelledBody(CancelNote.HEALTH.text())).startsWith("박서연님이 ").endsWith(" 밥약을 취소했어요. 이유: 몸이 좋지 않아요");
    }

    @Test
    void 이유가_없으면_예전_문구_그대로() {
        assertThat(cancelledBody(null)).endsWith(" 밥약을 취소했어요.");
    }
}
