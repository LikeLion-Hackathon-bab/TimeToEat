package com.example.timetoeat.infra.push;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 웹 푸시를 전용 스레드에서 보낸다(#566). 알림 저장은 FCM 응답을 기다리지 않고 바로 끝난다.
 * 예전에는 알림 저장과 FCM 발송이 한 작업이라, FCM 이 느려지면(토큰마다 최대 5초) 알림 스레드 2개가 묶여
 * 다른 사람의 알림이 알림함에 늦게 떴다. notification-queue 소비자도 같은 이유로 기다렸다.
 *
 * 푸시는 최선 노력이다. 알림은 이미 저장돼 있어 앱 알림함에서 보인다. 그래서 큐가 차거나 종료 중이면 버리고 경고만 남긴다.
 * 스레드는 작업이 없으면 사라진다(allowCoreThreadTimeOut).
 */
@Slf4j
public class AsyncPushSender implements PushSender, DisposableBean {
    static final int THREADS = 2;
    static final int QUEUE_CAPACITY = 1_000;
    /** 종료 때 남은 푸시를 기다리는 시간. 종료 시간 합(ShutdownBudgetTest)에 들어간다. */
    public static final int AWAIT_TERMINATION_SECONDS = 5;

    private final PushSender delegate;
    private final ThreadPoolExecutor executor;

    public AsyncPushSender(PushSender delegate) {
        this(delegate, THREADS, QUEUE_CAPACITY);
    }

    AsyncPushSender(PushSender delegate, int threads, int queueCapacity) {
        this.delegate = delegate;
        AtomicInteger seq = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(threads, threads, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queueCapacity),
                r -> {
                    Thread t = new Thread(r, "push-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                (r, pool) -> log.warn("push dropped: queue full or shutting down"));
        this.executor.allowCoreThreadTimeOut(true);
    }

    @Override
    public void send(Long receiverId, PushMessage message) {
        executor.execute(() -> { // 큐가 차거나 종료 중이면 거절 처리기가 경고만 남긴다
            try {
                delegate.send(receiverId, message);
            } catch (RuntimeException e) {
                log.warn("push send failed receiver={} msg={}", receiverId, e.getMessage());
            }
        });
    }

    /** 실제 발송기(설정 시험용). */
    PushSender delegate() {
        return delegate;
    }

    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(AWAIT_TERMINATION_SECONDS, TimeUnit.SECONDS)) {
            int left = executor.shutdownNow().size();
            log.warn("종료 중 보내지 못한 웹 푸시 {}건(알림은 알림함에 남아 있다)", left);
        }
    }
}
