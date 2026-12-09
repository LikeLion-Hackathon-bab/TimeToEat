package com.example.timetoeat.domain.notification.listener;

import com.example.timetoeat.domain.notification.event.NotificationEvents.PostLiked;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** #566: 알림 스레드는 큐가 차기 전에도 4개가 같이 돈다(예전 core 2 / max 4 는 사실상 2개). */
class NotificationTriggerListenerPoolTest {

    @Test
    void fourSlowTasksRunAtTheSameTime() throws Exception {
        var recorder = mock(NotificationTriggerRecorder.class);
        var started = new CountDownLatch(NotificationTriggerListener.THREADS);
        var release = new CountDownLatch(1);
        doAnswer(inv -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(recorder).onLiked(any());
        var listener = new NotificationTriggerListener(recorder);
        try {
            for (long i = 0; i < NotificationTriggerListener.THREADS; i++) listener.on(new PostLiked(i, 1L, 2L));
            assertTrue(started.await(2, TimeUnit.SECONDS), "느린 작업 4개가 같이 돌지 않았다");
        } finally {
            release.countDown();
            listener.shutdown();
        }
    }
}
