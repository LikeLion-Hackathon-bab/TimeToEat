package com.example.timetoeat.domain.notification.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 회원이 지운 알림의 dedup_key 를 잠시 기억한다(#402).
 * 알림 삭제는 행을 지워 dedup_key 도 같이 사라진다. 그러면 1분마다 도는 약속 리마인더나 좋아요 껐다 켜기가
 * 같은 알림과 푸시를 다시 만들었다. 알림 표에 칸을 더하지 않고(운영은 ddl-auto=validate) Redis 에 표시만 남긴다.
 * 리마인더는 전날 20~22시와 약속 1시간 전 안쪽에서만 다시 만들어지므로 {@link #TTL} 이면 충분하다.
 * Redis 가 안 되면 예전처럼 동작한다(삭제는 그대로 하고, 생성 쪽은 지운 적 없다고 본다).
 * 장애 때 알림 스레드와 삭제 요청(트랜잭션 안)이 Redisson 기본 대기(수십 초)만큼 묶이지 않게,
 * 한 번에 {@link #CALL_TIMEOUT} 까지만 기다리고 실패하면 {@link #BACKOFF} 동안 Redis 를 부르지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeletedNotificationKeys {
    static final Duration TTL = Duration.ofDays(7);
    private static final String PREFIX = "notification:deleted:";

    static final Duration CALL_TIMEOUT = Duration.ofMillis(300);
    static final Duration BACKOFF = Duration.ofSeconds(10);

    private final RedissonClient redisson;
    /** 이 시각(System.nanoTime) 전까지는 Redis 를 부르지 않는다. */
    private volatile long skipUntil = 0;

    public void remember(String dedupKey) {
        if (dedupKey == null) return;
        if (backingOff()) return;
        try {
            redisson.getBucket(PREFIX + dedupKey, StringCodec.INSTANCE).setAsync("1", TTL)
                    .toCompletableFuture().get(CALL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            failed(e, "지운 알림 표시 실패(다시 생길 수 있음) key={}", dedupKey);
        }
    }

    public boolean wasDeleted(String dedupKey) {
        if (dedupKey == null) return false;
        if (backingOff()) return false;
        try {
            return Boolean.TRUE.equals(redisson.getBucket(PREFIX + dedupKey, StringCodec.INSTANCE).isExistsAsync()
                    .toCompletableFuture().get(CALL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
        } catch (Exception e) {
            failed(e, "지운 알림 표시 조회 실패 key={}", dedupKey);
            return false;
        }
    }

    private boolean backingOff() {
        return System.nanoTime() - skipUntil < 0;
    }

    private void failed(Exception e, String message, String dedupKey) {
        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        skipUntil = System.nanoTime() + BACKOFF.toNanos();
        log.warn(message + " ({}, {}초 동안 건너뜀)", dedupKey, e.getClass().getSimpleName(), BACKOFF.toSeconds());
    }
}
