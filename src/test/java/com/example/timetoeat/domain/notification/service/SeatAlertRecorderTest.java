package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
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
        var recorder = new SeatAlertRecorder(notifications, subs, mock(MemberJpaRepository.class), jdbc, clock);

        recorder.onSeatOpened(new SeatOpened(7L));
        at.set(Instant.parse("2026-11-30T03:00:00.900Z")); // 같은 초
        recorder.onSeatOpened(new SeatOpened(7L));

        var keys = ArgumentCaptor.forClass(String.class);
        verify(notifications, times(2)).notify(eq(3L), eq(NotificationType.SEAT_OPENED), anyString(), anyString(), anyString(), keys.capture());
        assertThat(keys.getAllValues()).doesNotHaveDuplicates();
    }
}
