package com.example.timetoeat.domain.notification.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 회원이 지운 알림의 dedup_key 를 잠시 기억한다(#402).
 * 알림 삭제는 행을 지워 dedup_key 도 같이 사라진다. 그러면 1분마다 도는 약속 리마인더나 좋아요 껐다 켜기가
 * 같은 알림과 푸시를 다시 만들었다. 알림 표에 칸을 더하지 않고(운영은 ddl-auto=validate) Redis 에 표시만 남긴다.
 * 리마인더는 약속 30분 전 안쪽에서만 다시 만들어지므로 {@link #TTL} 이면 충분하다.
 * Redis 가 안 되면 예전처럼 동작한다(삭제는 그대로 하고, 생성 쪽은 지운 적 없다고 본다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeletedNotificationKeys {
    static final Duration TTL = Duration.ofDays(7);
    private static final String PREFIX = "notification:deleted:";

    private final RedissonClient redisson;

    public void remember(String dedupKey) {
        if (dedupKey == null) return;
        try {
            redisson.getBucket(PREFIX + dedupKey, StringCodec.INSTANCE).set("1", TTL);
        } catch (RuntimeException e) {
            log.warn("지운 알림 표시 실패(다시 생길 수 있음) key={} msg={}", dedupKey, e.getMessage());
        }
    }

    public boolean wasDeleted(String dedupKey) {
        if (dedupKey == null) return false;
        try {
            return redisson.getBucket(PREFIX + dedupKey, StringCodec.INSTANCE).isExists();
        } catch (RuntimeException e) {
            log.warn("지운 알림 표시 조회 실패 key={} msg={}", dedupKey, e.getMessage());
            return false;
        }
    }
}
