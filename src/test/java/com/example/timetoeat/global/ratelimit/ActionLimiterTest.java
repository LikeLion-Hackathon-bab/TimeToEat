package com.example.timetoeat.global.ratelimit;

import org.junit.jupiter.api.Test;
import org.redisson.api.RFuture;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisConnectionException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ActionLimiterTest {

    private static ActionLimitProperties props(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("app.action-limit", ActionLimitProperties.class);
    }

    @SuppressWarnings("unchecked")
    private static RScript scriptReturning(RFuture<Object> future) {
        RScript script = mock(RScript.class);
        when(script.evalAsync(any(RScript.Mode.class), anyString(), any(RScript.ReturnType.class), anyList(), any(Object[].class)))
                .thenReturn(future);
        return script;
    }

    @SuppressWarnings("unchecked")
    private static RFuture<Object> done(Object value) {
        RFuture<Object> f = mock(RFuture.class);
        when(f.toCompletableFuture()).thenReturn(CompletableFuture.completedFuture(value));
        return f;
    }

    @SuppressWarnings("unchecked")
    private static RFuture<Object> failed(Throwable t) {
        RFuture<Object> f = mock(RFuture.class);
        when(f.toCompletableFuture()).thenReturn(CompletableFuture.failedFuture(t));
        return f;
    }

    @Test
    void defaultsComeFromTheActionTypeAndCanBeOverriddenByKebabName() {
        var d = props(Map.of());
        assertEquals(true, d.enabled());
        assertEquals("rl:", d.keyPrefix());
        assertEquals(10, d.burst(ActionType.ARTICLE_WRITE));
        assertEquals(Duration.ofMinutes(10), d.burstWindow(ActionType.ARTICLE_WRITE));
        assertEquals(30, d.daily(ActionType.ARTICLE_WRITE));
        assertEquals(20, d.burst(ActionType.COMMENT));
        assertEquals(300, d.daily(ActionType.COMMENT));

        var o = props(Map.of("app.action-limit.enabled", "false",
                "app.action-limit.limits.comment.burst", "30",
                "app.action-limit.limits.comment.burst-window", "2m"));
        assertEquals(false, o.enabled());
        assertEquals(30, o.burst(ActionType.COMMENT));
        assertEquals(Duration.ofMinutes(2), o.burstWindow(ActionType.COMMENT));
        assertEquals(300, o.daily(ActionType.COMMENT), "적지 않은 값은 기본값");
        assertEquals(10, o.burst(ActionType.ARTICLE_WRITE));
    }

    @Test
    void passesWhenTheScriptSaysZeroAndSendsBothWindows() {
        RedissonClient redisson = mock(RedissonClient.class);
        RScript script = scriptReturning(done(0L));
        when(redisson.getScript(any(org.redisson.client.codec.Codec.class))).thenReturn(script);

        new ActionLimiter(redisson, props(Map.of())).check(ActionType.COMMENT, 7L);

        verify(script).evalAsync(eq(RScript.Mode.READ_WRITE), eq(ActionLimiter.SCRIPT), eq(RScript.ReturnType.LONG),
                eq(List.of("rl:{COMMENT:7}:b", "rl:{COMMENT:7}:d")),
                eq("20"), eq("60000"), eq("300"), eq(String.valueOf(Duration.ofHours(24).toMillis())));
    }

    @Test
    void blockedGives429WithRetryAfterRoundedUpToSeconds() {
        RedissonClient redisson = mock(RedissonClient.class);
        RScript script = scriptReturning(done(1_200L));
        when(redisson.getScript(any(org.redisson.client.codec.Codec.class))).thenReturn(script);

        var e = assertThrows(ActionLimitExceededException.class,
                () -> new ActionLimiter(redisson, props(Map.of())).check(ActionType.ARTICLE_WRITE, 1L));
        assertEquals(2, e.getRetryAfterSeconds());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.getBaseError().getHttpStatus());
        assertEquals("ARTICLE_TOO_MANY", e.getBaseError().getCode());
    }

    @Test
    void redisErrorLetsTheRequestThroughAndBacksOff() {
        RedissonClient redisson = mock(RedissonClient.class);
        RScript script = scriptReturning(failed(new RedisConnectionException("down")));
        when(redisson.getScript(any(org.redisson.client.codec.Codec.class))).thenReturn(script);
        var limiter = new ActionLimiter(redisson, props(Map.of()));

        assertDoesNotThrow(() -> limiter.check(ActionType.COMMENT, 1L));
        // 잠깐 동안은 Redis 를 다시 부르지 않는다(장애 중 요청마다 기다리지 않게)
        assertDoesNotThrow(() -> limiter.check(ActionType.COMMENT, 1L));
        verify(redisson, times(1)).getScript(any(org.redisson.client.codec.Codec.class));
    }

    @Test
    void disabledNeverCallsRedis() {
        RedissonClient redisson = mock(RedissonClient.class);
        new ActionLimiter(redisson, props(Map.of("app.action-limit.enabled", "false"))).check(ActionType.COMMENT, 1L);
        verify(redisson, never()).getScript(any(org.redisson.client.codec.Codec.class));
    }

    @Test
    void everyMessageIsKoreanAndEndsLikeTheOtherServerMessages() {
        for (ActionType t : ActionType.values()) {
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, t.getHttpStatus());
            org.junit.jupiter.api.Assertions.assertTrue(t.getMessage().endsWith("시도해 주세요."), t.getMessage());
            org.junit.jupiter.api.Assertions.assertTrue(t.getDaily() >= t.getBurst(), t.name());
        }
    }
}
