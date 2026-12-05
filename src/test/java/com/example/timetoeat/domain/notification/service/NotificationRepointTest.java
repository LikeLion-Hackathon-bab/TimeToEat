package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.entity.Notification;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.repository.NotificationRepository;
import com.example.timetoeat.infra.push.PushMessage;
import com.example.timetoeat.infra.push.PushSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.function.Predicate;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #502: 한 시간 안의 재초대가 합쳐질 때 남은 알림이 새 초대장을 가리키고 다시 안 읽음이 된다. */
class NotificationRepointTest {
    private static final String KEY = "INVITATION_SENT:1:2:2026-12-05T12:00";
    private static final Predicate<String> NEWER = old -> NotificationEventRecorder.invitationIdOf(old) < 8L;

    private NotificationRepository repo;
    private PushSender push;
    private NotificationSettingService settings;
    private DeletedNotificationKeys deleted;
    private NotificationCommandService command;

    @BeforeEach
    void setUp() {
        repo = mock(NotificationRepository.class);
        push = mock(PushSender.class);
        settings = mock(NotificationSettingService.class);
        deleted = mock(DeletedNotificationKeys.class);
        when(settings.allowsPush(anyLong(), any())).thenReturn(true);
        command = new NotificationCommandService(repo, push, deleted, Clock.systemDefaultZone(), settings);
    }

    private Notification existing(String url, boolean read) {
        var n = Notification.builder().receiverId(2L).type(NotificationType.INVITATION_SENT)
                .title("식사 초대가 도착했어요").body("가람님이 함께 밥 먹자고 초대했어요.").url(url).dedupKey(KEY).build();
        ReflectionTestUtils.setField(n, "id", 50L);
        if (read) n.markRead(LocalDateTime.now());
        when(repo.findByDedupKey(KEY)).thenReturn(Optional.of(n));
        when(repo.repoint(eq(50L), eq(url), anyString())).thenReturn(1);
        return n;
    }

    private void reinvite() {
        command.notifyOrRepoint(2L, NotificationType.INVITATION_SENT, "식사 초대가 도착했어요",
                "가람님이 함께 밥 먹자고 초대했어요.", "/read-invitation/8", KEY, NEWER);
    }

    @Test
    void readOldInvitationIsRepointedAndPushedAgain() {
        // 거절하려고 알림을 눌러 읽음 → 다시 초대
        existing("/read-invitation/7", true);
        reinvite();
        verify(repo).repoint(50L, "/read-invitation/7", "/read-invitation/8");
        verify(repo, never()).saveAndFlush(any());
        verify(push).send(2L, new PushMessage("식사 초대가 도착했어요", "가람님이 함께 밥 먹자고 초대했어요.", "/read-invitation/8"));
    }

    @Test
    void unreadOldInvitationIsRepointedSilently() {
        existing("/read-invitation/7", false);
        reinvite();
        verify(repo).repoint(50L, "/read-invitation/7", "/read-invitation/8");
        verifyNoInteractions(push);
    }

    @Test
    void pushOffBySettingOnlyRepoints() {
        existing("/read-invitation/7", true);
        when(settings.allowsPush(2L, NotificationType.INVITATION_SENT)).thenReturn(false);
        reinvite();
        verify(repo).repoint(50L, "/read-invitation/7", "/read-invitation/8");
        verifyNoInteractions(push);
    }

    @Test
    void redeliveryOfTheSameInvitationChangesNothing() {
        existing("/read-invitation/8", true);
        reinvite();
        verify(repo, never()).repoint(anyLong(), any(), any());
        verifyNoInteractions(push);
    }

    @Test
    void lateOldEventDoesNotPointBackToTheOldInvitation() {
        existing("/read-invitation/9", true);
        reinvite();
        verify(repo, never()).repoint(anyLong(), any(), any());
        verifyNoInteractions(push);
    }

    @Test
    void lostRaceDoesNotPush() {
        existing("/read-invitation/7", true);
        when(repo.repoint(anyLong(), any(), any())).thenReturn(0);
        reinvite();
        verifyNoInteractions(push);
    }

    @Test
    void firstInvitationIsCreatedAsUsual() {
        when(repo.findByDedupKey(KEY)).thenReturn(Optional.empty());
        reinvite();
        verify(repo).saveAndFlush(any());
        verify(push).send(eq(2L), any());
        verify(repo, never()).repoint(anyLong(), any(), any());
    }

    @Test
    void deletedKeyIsNotRecreated() {
        when(repo.findByDedupKey(KEY)).thenReturn(Optional.empty());
        when(deleted.wasDeleted(KEY)).thenReturn(true);
        reinvite();
        verify(repo, never()).saveAndFlush(any());
        verifyNoInteractions(push);
    }
}
