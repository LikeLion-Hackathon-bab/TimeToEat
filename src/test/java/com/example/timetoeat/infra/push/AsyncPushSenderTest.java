package com.example.timetoeat.infra.push;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** #566: 푸시는 전용 스레드에서 보내 호출한 쪽(알림 저장)이 FCM 응답을 기다리지 않는다. */
class AsyncPushSenderTest {
    private static final PushMessage MSG = new PushMessage("제목", "본문", "/x");

    @Test
    void callerDoesNotWaitForASlowSender() throws Exception {
        var release = new CountDownLatch(1);
        var sent = new AtomicInteger();
        var sender = new AsyncPushSender((id, m) -> {
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            sent.incrementAndGet();
        });
        long start = System.nanoTime();
        for (long i = 0; i < 8; i++) sender.send(i, MSG);
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 500, "느린 발송기를 기다렸다");
        assertEquals(0, sent.get());
        release.countDown();
        sender.destroy();
        assertEquals(8, sent.get(), "종료할 때 남은 푸시를 마저 보낸다");
    }

    @Test
    void failureIsSwallowedAndLaterPushesStillGo() throws Exception {
        var sent = new AtomicInteger();
        var sender = new AsyncPushSender((id, m) -> {
            if (id == 1L) throw new IllegalStateException("fcm down");
            sent.incrementAndGet();
        });
        assertDoesNotThrow(() -> sender.send(1L, MSG));
        sender.send(2L, MSG);
        sender.destroy();
        assertEquals(1, sent.get());
    }

    @Test
    void fullQueueDropsInsteadOfBlockingTheCaller() throws Exception {
        var release = new CountDownLatch(1);
        var sent = new AtomicInteger();
        var sender = new AsyncPushSender((id, m) -> {
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            sent.incrementAndGet();
        }, 1, 2);
        long start = System.nanoTime();
        for (long i = 0; i < 10; i++) assertDoesNotThrow(() -> sender.send(1L, MSG)); // 1개 실행 + 2개 대기, 나머지는 버림
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 500);
        release.countDown();
        sender.destroy();
        assertEquals(3, sent.get());
    }

    @Test
    void sendAfterShutdownIsDroppedQuietly() throws Exception {
        var sent = new AtomicInteger();
        var sender = new AsyncPushSender((id, m) -> sent.incrementAndGet());
        sender.destroy();
        assertDoesNotThrow(() -> sender.send(1L, MSG));
        assertEquals(0, sent.get());
    }
}
