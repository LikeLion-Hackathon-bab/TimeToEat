package com.example.timetoeat.domain.notification.listener;

import com.example.timetoeat.domain.notification.event.NotificationEvents.AnnouncementJoined;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** #236: 앱 안 알림 스레드는 일시 DB 오류만 두 번 더 해 보고, 그 밖의 오류는 한 번으로 끝낸다. */
class NotificationTriggerListenerRetryTest {
    private NotificationTriggerRecorder recorder;
    private NotificationTriggerListener listener;
    private final AnnouncementJoined joined = new AnnouncementJoined(1L, 2L, 3L, "강남역", 1, 3, LocalDateTime.of(2026, 11, 29, 13, 0));

    @BeforeEach
    void setUp() {
        recorder = mock(NotificationTriggerRecorder.class);
        listener = new NotificationTriggerListener(recorder, new long[]{10, 10});
    }

    @AfterEach
    void tearDown() {
        listener.shutdown();
    }

    @Test
    void transientFailureIsRetriedUntilItWorks() {
        doThrow(new CannotCreateTransactionException("no connection"))
                .doThrow(new CannotAcquireLockException("lock wait timeout"))
                .doNothing()
                .when(recorder).onJoined(any());
        listener.on(joined);
        verify(recorder, timeout(2_000).times(3)).onJoined(joined);
    }

    @Test
    void transientFailureStopsAfterThreeTries() throws Exception {
        doThrow(new CannotCreateTransactionException("db down")).when(recorder).onJoined(any());
        listener.on(joined);
        verify(recorder, timeout(2_000).times(3)).onJoined(joined);
        Thread.sleep(100);
        verify(recorder, times(3)).onJoined(joined);
    }

    @Test
    void wrappedJdbcTransientFailureIsRetried() {
        doThrow(new org.springframework.orm.jpa.JpaSystemException(new RuntimeException(new java.sql.SQLTransientConnectionException("pool timeout"))))
                .doNothing()
                .when(recorder).onJoined(any());
        listener.on(joined);
        verify(recorder, timeout(2_000).times(2)).onJoined(joined);
    }

    @Test
    void otherFailureIsNotRetried() throws Exception {
        doThrow(new DataIntegrityViolationException("bad data")).when(recorder).onJoined(any());
        listener.on(joined);
        verify(recorder, timeout(2_000)).onJoined(joined);
        Thread.sleep(100);
        verify(recorder, times(1)).onJoined(joined);
    }
}
