package com.example.timetoeat.domain.participation.request;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.notification.event.NotificationEvents.JoinClosed;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** 모집이 끝나면 기다리던 승인제 신청을 닫고 신청자마다 알린다(#478 직접 마감, #501 시간 만료). */
class PendingJoinRequestCloserTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);

    private final JoinRequestRepository repo = mock(JoinRequestRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PendingJoinRequestCloser closer = new PendingJoinRequestCloser(repo, events);

    private static JoinRequestEntity pending(long id, long memberId) {
        var member = MemberEntity.builder().id(memberId).username("신청" + memberId).build();
        var r = new JoinRequestEntity(null, member, NOW.minusHours(1));
        ReflectionTestUtils.setField(r, "id", id);
        return r;
    }

    @Test
    void closesEveryPendingRequestAndTellsEachRequester() {
        var a = pending(70L, 3L);
        var b = pending(71L, 4L);
        when(repo.findByPostAndStatus(9L, JoinRequestStatus.PENDING)).thenReturn(List.of(a, b));

        assertThat(closer.closeAll(9L, "강남역", true, NOW)).isEqualTo(2);

        assertThat(a.getStatus()).isEqualTo(JoinRequestStatus.REJECTED);
        assertThat(b.getStatus()).isEqualTo(JoinRequestStatus.REJECTED);
        assertThat(a.getDecidedAt()).isEqualTo(NOW);
        verify(events).publishEvent(new JoinClosed(9L, 70L, 3L, "강남역", true));
        verify(events).publishEvent(new JoinClosed(9L, 71L, 4L, "강남역", true));
    }

    @Test
    void nothingPendingPublishesNothing() {
        when(repo.findByPostAndStatus(9L, JoinRequestStatus.PENDING)).thenReturn(List.of());
        assertThat(closer.closeAll(9L, "강남역", false, NOW)).isZero();
        verifyNoInteractions(events);
    }
}
