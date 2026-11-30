package com.example.timetoeat.domain.notification.service;

import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.redisson.api.RFuture;
import org.redisson.api.RedissonClient;
import org.redisson.misc.CompletableFutureWrapper;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** #402: Redis 가 응답하지 않아도 알림 만들기·지우기가 수십 초씩 묶이지 않는다. */
class DeletedNotificationKeysTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Test
    void hangingRedisIsCutShortAndSkippedForAWhile() {
        RedissonClient redisson = mock(RedissonClient.class);
        RBucket bucket = mock(RBucket.class);
        when(redisson.getBucket(anyString(), any())).thenReturn(bucket);
        RFuture<Boolean> never = new CompletableFutureWrapper<>(new CompletableFuture<>());
        when(bucket.isExistsAsync()).thenReturn(never);
        var keys = new DeletedNotificationKeys(redisson);

        long start = System.nanoTime();
        assertThat(keys.wasDeleted("k1")).isFalse();
        assertThat(keys.wasDeleted("k2")).isFalse();
        keys.remember("k3");
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(tookMs).isLessThan(DeletedNotificationKeys.CALL_TIMEOUT.toMillis() * 3);
        verify(bucket, times(1)).isExistsAsync();
        verify(bucket, never()).setAsync(any(), any());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Test
    void healthyRedisAnswers() {
        RedissonClient redisson = mock(RedissonClient.class);
        RBucket bucket = mock(RBucket.class);
        when(redisson.getBucket(anyString(), any())).thenReturn(bucket);
        when(bucket.isExistsAsync()).thenReturn(new CompletableFutureWrapper<>(true));
        assertThat(new DeletedNotificationKeys(redisson).wasDeleted("k")).isTrue();
    }
}
