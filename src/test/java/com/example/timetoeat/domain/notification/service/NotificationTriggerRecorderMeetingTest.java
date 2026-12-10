package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomEntered;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 대기실 입장·확정·리마인더 알림의 받는 사람·문구·이동 경로·dedup 키를 고정한다(#586 구조 정리 전후로 같아야 한다).
 * 조회 SQL 도 앞부분으로 고정한다.
 */
class NotificationTriggerRecorderMeetingTest {
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 10, 12, 30);
    private static final LocalDateTime ROUND = LocalDateTime.of(2026, 12, 9, 18, 0);

    private NotificationCommandService notifications;
    private JdbcTemplate jdbc;
    private NotificationTriggerRecorder recorder;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationCommandService.class);
        jdbc = mock(JdbcTemplate.class);
        var members = mock(MemberJpaRepository.class);
        when(members.findById(anyLong())).thenReturn(Optional.empty());
        when(members.findById(1L)).thenReturn(Optional.of(MemberEntity.builder().id(1L).username("가람").build()));
        // 11:30 KST: 12:30 약속의 1시간 안쪽
        Clock clock = Clock.fixed(AT.minusHours(1).atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
        recorder = new NotificationTriggerRecorder(notifications, new MemberNames(members), mock(ArticleTagRepository.class),
                mock(ArticleRepository.class), jdbc, clock);

        when(jdbc.queryForList(startsWith("select member_id, location, expired_at from post where id=?"), eq(9L)))
                .thenReturn(List.of(Map.of("member_id", 1L, "location", "강남역", "expired_at", Timestamp.valueOf(ROUND))));
        when(jdbc.queryForList(startsWith("select member_id from participation where post_id=?"), eq(Long.class), eq(9L)))
                .thenReturn(List.of(2L, 3L));
        when(jdbc.queryForList(startsWith("select p.member_id, p.meeting_at, cm.restaurant from confirmed_meeting cm"), eq(9L)))
                .thenReturn(List.of(Map.of("member_id", 1L, "meeting_at", Timestamp.valueOf(AT), "restaurant", "국밥집")));
        when(jdbc.queryForList(startsWith("select inviter_id, invitee_id from invitation where id=?"), eq(5L)))
                .thenReturn(List.of(Map.of("inviter_id", 1L, "invitee_id", 2L)));
        when(jdbc.queryForList(startsWith("select meeting_at, restaurant from confirmed_invitation_meeting where invitation_id=?"), eq(5L)))
                .thenReturn(List.of(Map.of("meeting_at", AT, "restaurant", "초밥집")));
        when(jdbc.queryForList(startsWith("select inviter_id from invitation_group where id=?"), eq(Long.class), eq(7L)))
                .thenReturn(List.of(1L));
        when(jdbc.queryForList(startsWith("select i.invitee_id from invitation_group_member gm"), eq(Long.class), eq(7L)))
                .thenReturn(List.of(2L, 4L));
    }

    @Test
    void roomEnteredTellsEveryoneElseInEachKindOfRoom() {
        recorder.onRoomEntered(new RoomEntered(RoomKind.ANNOUNCEMENT, 9L, 2L));
        recorder.onRoomEntered(new RoomEntered(RoomKind.INVITATION, 5L, 2L));
        recorder.onRoomEntered(new RoomEntered(RoomKind.INVITATION_GROUP, 7L, 1L));

        for (long r : new long[]{1L, 3L})
            verify(notifications).notify(r, NotificationType.MEETING_COORDINATING, "밥약 조율이 시작됐어요",
                    "친구님이 강남역 밥약 대기실에 들어왔어요.", "/announcement/waiting/9",
                    "MEETING_COORDINATING:A:9:" + ROUND + ":" + r);
        verify(notifications).notify(1L, NotificationType.MEETING_COORDINATING, "밥약 조율이 시작됐어요",
                "친구님이 초대 대기실에 들어왔어요.", "/invitation/waiting/5", "MEETING_COORDINATING:I:5:1");
        for (long r : new long[]{2L, 4L})
            verify(notifications).notify(r, NotificationType.MEETING_COORDINATING, "밥약 조율이 시작됐어요",
                    "가람님이 그룹 초대 대기실에 들어왔어요.", "/invitation/waiting/g7", "MEETING_COORDINATING:G:7:" + r);
        verifyNoMoreInteractions(notifications);
    }

    @Test
    void confirmedGoesToEveryMember() {
        recorder.onConfirmed(new MeetingConfirmed(RoomKind.ANNOUNCEMENT, 9L));
        recorder.onConfirmed(new MeetingConfirmed(RoomKind.INVITATION, 5L));
        recorder.onConfirmed(new MeetingConfirmed(RoomKind.INVITATION_GROUP, 7L)); // 결과 행 없음: 알림 없음
        for (long r : new long[]{1L, 2L, 3L})
            verify(notifications).notify(r, NotificationType.MEETING_CONFIRMED, "밥약이 확정됐어요",
                    "12월 10일 12:30 국밥집에서 만나요.", "/meeting?type=ANNOUNCEMENT&id=9", "MEETING_CONFIRMED:A:9:" + r);
        for (long r : new long[]{1L, 2L})
            verify(notifications).notify(r, NotificationType.MEETING_CONFIRMED, "밥약이 확정됐어요",
                    "12월 10일 12:30 초밥집에서 만나요.", "/meeting?type=INVITATION&id=5", "MEETING_CONFIRMED:I:5:" + r);
        verifyNoMoreInteractions(notifications);
    }

    @Test
    void remindersUseTheirOwnTextAndKey() {
        targets();

        org.junit.jupiter.api.Assertions.assertEquals(5, recorder.remindUpcoming());
        for (long r : new long[]{1L, 2L, 3L})
            verify(notifications).notify(r, NotificationType.MEETING_REMINDER, "곧 밥약이 있어요",
                    "12:30 국밥집 밥약이 1시간 안에 시작돼요.", "/meeting?type=ANNOUNCEMENT&id=9",
                    "MEETING_REMINDER:A:9:" + AT + ":" + r);

        org.junit.jupiter.api.Assertions.assertEquals(5, recorder.remindDayBefore(AT.minusDays(1).withHour(20).withMinute(0)));
        for (long r : new long[]{1L, 2L})
            verify(notifications).notify(r, NotificationType.MEETING_REMINDER, "내일 밥약이 있어요",
                    "내일 12:30 초밥집 밥약이 있어요. 못 가게 되면 미리 알려 주세요.", "/meeting?type=INVITATION&id=5",
                    "MEETING_REMINDER_D1:I:5:" + AT + ":" + r);
    }

    private void targets() {
        when(jdbc.query(startsWith("select cm.post_id, p.meeting_at from confirmed_meeting cm join post p"), any(RowMapper.class), any(), any()))
                .thenReturn(List.of(new MeetingDirectory.Target(RoomKind.ANNOUNCEMENT, 9L, AT)));
        when(jdbc.query(startsWith("select invitation_id, meeting_at from confirmed_invitation_meeting"), any(RowMapper.class), any(), any()))
                .thenReturn(List.of(new MeetingDirectory.Target(RoomKind.INVITATION, 5L, AT)));
        when(jdbc.query(startsWith("select group_id, meeting_at from confirmed_invitation_group_meeting"), any(RowMapper.class), any(), any()))
                .thenReturn(List.of());
    }

    /** 모두 확인한 약속은 다음 실행에서 명단·dedup 을 다시 보지 않는다. 만날 시각이 바뀌면 다시 본다. */
    @Test
    void reminderSkipsMeetingsAlreadyCheckedUntilTimeChanges() {
        targets();
        org.junit.jupiter.api.Assertions.assertEquals(5, recorder.remindUpcoming());
        clearInvocations(notifications, jdbc);

        org.junit.jupiter.api.Assertions.assertEquals(0, recorder.remindUpcoming());
        verifyNoInteractions(notifications);
        verify(jdbc, times(3)).query(anyString(), any(RowMapper.class), any(), any()); // 확정 목록 SQL 3개뿐
        verifyNoMoreInteractions(jdbc);

        // 같은 공고의 만날 시각이 바뀌면(키가 달라짐) 다시 확인한다
        when(jdbc.query(startsWith("select cm.post_id, p.meeting_at from confirmed_meeting cm join post p"), any(RowMapper.class), any(), any()))
                .thenReturn(List.of(new MeetingDirectory.Target(RoomKind.ANNOUNCEMENT, 9L, AT.plusMinutes(10))));
        org.junit.jupiter.api.Assertions.assertEquals(3, recorder.remindUpcoming());
    }

    /** 확인 중 예외가 나면 기억하지 않아 다음 실행에서 다시 본다. */
    @Test
    void failedReminderIsCheckedAgainNextRun() {
        targets();
        doThrow(new RuntimeException("db down")).when(notifications)
                .notify(eq(2L), eq(NotificationType.MEETING_REMINDER), any(), any(), any(), startsWith("MEETING_REMINDER:I:5:"));
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, recorder::remindUpcoming);
        doNothing().when(notifications).notify(anyLong(), any(), any(), any(), any(), anyString());
        clearInvocations(notifications);
        // 공고(9)는 끝났고 초대(5)만 다시 본다
        org.junit.jupiter.api.Assertions.assertEquals(2, recorder.remindUpcoming());
        verify(notifications, times(2)).notify(anyLong(), eq(NotificationType.MEETING_REMINDER), any(), any(),
                eq("/meeting?type=INVITATION&id=5"), startsWith("MEETING_REMINDER:I:5:"));
        verifyNoMoreInteractions(notifications);
    }
}
