package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents.JoinClosed;
import com.example.timetoeat.domain.notification.event.NotificationEvents.SeatOpened;
import com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 같은 1초 안에 난 빈자리 알림 두 개가 같은 중복 키를 받아 두 번째가 버려지던 문제(SeatAlertApprovalIT 가끔 실패). */
class SeatAlertRecorderTest {

    @Test
    void alertsWithinTheSameSecondGetDifferentDedupKeys() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(startsWith("select status"), eq(7L))).thenReturn(List.of(Map.of(
                "status", "OPEN", "expired_at", LocalDateTime.of(2030, 1, 1, 12, 0),
                "target_count", 4, "member_id", 1L, "location", "강남역")));
        when(jdbc.queryForList(startsWith("select member_id from participation "), eq(Long.class), eq(7L))).thenReturn(List.of(2L));
        when(jdbc.queryForList(startsWith("select member_id from participation_request"), eq(Long.class), eq(7L))).thenReturn(List.of());
        var subs = mock(SubscriptionRepository.class);
        when(subs.findMemberIdsByPostId(7L)).thenReturn(List.of(3L));
        when(subs.claimSeatAlert(anyLong(), anyLong(), any(), any())).thenReturn(1);
        var notifications = mock(NotificationCommandService.class);

        var at = new AtomicReference<>(Instant.parse("2026-11-30T03:00:00.100Z"));
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return at.get(); }
        };
        var recorder = new SeatAlertRecorder(notifications, subs, new MemberNames(mock(MemberJpaRepository.class)), jdbc, clock);

        recorder.onSeatOpened(new SeatOpened(7L));
        at.set(Instant.parse("2026-11-30T03:00:00.900Z")); // 같은 초
        recorder.onSeatOpened(new SeatOpened(7L));

        var keys = ArgumentCaptor.forClass(String.class);
        verify(notifications, times(2)).notify(eq(3L), eq(NotificationType.SEAT_OPENED), anyString(), anyString(), anyString(), keys.capture());
        assertThat(keys.getAllValues()).doesNotHaveDuplicates();
    }

    @Test
    void closedRequestSaysWhetherTheOwnerClosedOrTimeRanOut() {
        var notifications = mock(NotificationCommandService.class);
        var recorder = new SeatAlertRecorder(notifications, mock(SubscriptionRepository.class), new MemberNames(mock(MemberJpaRepository.class)),
                mock(JdbcTemplate.class), Clock.systemDefaultZone());

        recorder.onJoinClosed(new JoinClosed(7L, 70L, 3L, "강남역"));
        verify(notifications).notify(3L, NotificationType.JOIN_REJECTED, "참가 신청이 마감됐어요",
                "강남역 공고 모집이 마감돼 이번 신청은 받지 못했어요.", "/matching?tab=announcement", "JOIN_REJECTED:70");

        // #501: 모집 시간이 끝나 닫힌 신청
        recorder.onJoinClosed(new JoinClosed(7L, 71L, 4L, "강남역", true));
        verify(notifications).notify(4L, NotificationType.JOIN_REJECTED, "참가 신청이 마감됐어요",
                "강남역 공고 모집 시간이 끝나 신청이 마감됐어요.", "/matching?tab=announcement", "JOIN_REJECTED:71");
    }

    // ---------- 보내지 않는 조건(#824) ----------

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 24, 12, 0);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SubscriptionRepository subs = mock(SubscriptionRepository.class);
    private final NotificationCommandService sent = mock(NotificationCommandService.class);
    private final SeatAlertRecorder recorder = new SeatAlertRecorder(sent, subs, new MemberNames(mock(MemberJpaRepository.class)), jdbc,
            Clock.fixed(NOW.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul")));

    /** 공고 7: 작성자 1, 목표 target, 참여자 joined. 구독자는 3. */
    private void post(String status, LocalDateTime expiredAt, int target, Long... joined) {
        when(jdbc.queryForList(startsWith("select status"), eq(7L))).thenReturn(List.of(Map.of(
                "status", status, "expired_at", expiredAt, "target_count", target, "member_id", 1L, "location", "강남역")));
        when(jdbc.queryForList(startsWith("select member_id from participation "), eq(Long.class), eq(7L))).thenReturn(List.of(joined));
        when(subs.findMemberIdsByPostId(7L)).thenReturn(List.of(3L));
        when(subs.claimSeatAlert(anyLong(), anyLong(), any(), any())).thenReturn(1);
    }

    @Test
    void closedPostSendsNothing() {
        // 대기실이 꾸려진 마감 공고에서 한 명이 빠진 경우: 들어올 수 없으니 보내지 않는다
        post("CLOSED", NOW.plusHours(1), 3, 2L);
        recorder.onSeatOpened(new SeatOpened(7L));
        verifyNoInteractions(sent);
        verify(subs, never()).claimSeatAlert(anyLong(), anyLong(), any(), any());
    }

    @Test
    void recruitTimeOverSendsNothing() {
        post("OPEN", NOW, 3, 2L); // 마감 시각 == 지금
        recorder.onSeatOpened(new SeatOpened(7L));
        verifyNoInteractions(sent);
        verify(subs, never()).claimSeatAlert(anyLong(), anyLong(), any(), any());
    }

    @Test
    void seatRefilledBeforeDeliverySendsNothing() {
        post("OPEN", NOW.plusHours(1), 2, 2L, 4L);
        recorder.onSeatOpened(new SeatOpened(7L));
        verifyNoInteractions(sent);
        verify(subs, never()).claimSeatAlert(anyLong(), anyLong(), any(), any());
    }

    @Test
    void missingPostSendsNothing() {
        when(jdbc.queryForList(startsWith("select status"), eq(7L))).thenReturn(List.of());
        recorder.onSeatOpened(new SeatOpened(7L));
        verifyNoInteractions(sent, subs);
    }

    // ---------- 받는 사람(#824) ----------

    @Test
    void skipsAuthorParticipantsBlockedAndRequestersAndTellsTheRest() {
        post("OPEN", NOW.plusHours(1), 4, 2L);
        when(subs.findMemberIdsByPostId(7L)).thenReturn(List.of(1L, 2L, 3L, 5L, 6L, 8L, 3L));
        when(jdbc.queryForList(startsWith("select blocked_id from member_block"), eq(Long.class), eq(1L), eq(1L))).thenReturn(List.of(5L));
        when(jdbc.queryForList(startsWith("select member_id from participation_request"), eq(Long.class), eq(7L))).thenReturn(List.of(6L));

        recorder.onSeatOpened(new SeatOpened(7L));

        // 작성자 1, 참여자 2, 차단 5, 대기·거절 신청자 6 은 빼고, 같은 구독자 3 은 한 번만
        verify(subs, times(1)).claimSeatAlert(eq(7L), eq(3L), any(), any());
        verify(subs, times(1)).claimSeatAlert(eq(7L), eq(8L), any(), any());
        verify(subs, times(2)).claimSeatAlert(anyLong(), anyLong(), any(), any());
        verify(sent).notify(eq(3L), eq(NotificationType.SEAT_OPENED), eq("빈자리가 생겼어요"),
                eq("강남역 공고에 자리가 났어요. 먼저 참여하는 사람이 들어가요."), eq("/matching?tab=announcement&post=7"), startsWith("SEAT_OPENED:7:3:"));
        verify(sent).notify(eq(8L), eq(NotificationType.SEAT_OPENED), anyString(), anyString(), anyString(), startsWith("SEAT_OPENED:7:8:"));
        verifyNoMoreInteractions(sent);
    }

    @Test
    void cooldownTakenSkipsThatSubscriberOnly() {
        post("OPEN", NOW.plusHours(1), 4, 2L);
        when(subs.findMemberIdsByPostId(7L)).thenReturn(List.of(3L, 8L));
        // 3 은 10분 안에 이미 받았다(차례를 못 잡음)
        when(subs.claimSeatAlert(eq(7L), eq(3L), eq(NOW), eq(NOW.minusMinutes(10)))).thenReturn(0);

        recorder.onSeatOpened(new SeatOpened(7L));

        verify(sent, never()).notify(eq(3L), any(), anyString(), anyString(), anyString(), anyString());
        verify(sent).notify(eq(8L), eq(NotificationType.SEAT_OPENED), anyString(), anyString(), anyString(), anyString());
    }
}
