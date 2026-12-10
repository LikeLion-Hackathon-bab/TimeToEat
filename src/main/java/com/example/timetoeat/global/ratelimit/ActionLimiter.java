package com.example.timetoeat.global.ratelimit;

import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 회원별 쓰기 횟수 제한. 짧은 창과 24시간 창 두 칸을 Redis 에서 같이 센다.
 *
 * - 창은 그 칸의 첫 요청부터 시작한다(INCR + PEXPIRE). 한도를 넘으면 그 칸이 비는 시각까지를 Retry-After 로 준다.
 * - 두 칸을 Lua 스크립트 하나로 본다. 둘 다 남아 있을 때만 둘 다 1씩 올린다(막힌 요청은 세지 않는다).
 * - Redis 가 없거나 늦으면 막지 않고 통과시킨다(fail-open). 한도는 악용을 막는 장치이고, Redis 장애로 글쓰기까지 멈추면 안 된다.
 *   한 번 실패하면 BACKOFF 동안은 Redis 를 부르지 않는다(DeletedNotificationKeys 와 같은 방식).
 * - 서버가 여러 대여도, 다시 띄워도 같은 칸을 센다(메모리 제한기와 다른 점).
 */
@Slf4j
@Component
@EnableConfigurationProperties(ActionLimitProperties.class)
public class ActionLimiter {
    static final Duration DAY = Duration.ofHours(24);
    static final Duration CALL_TIMEOUT = Duration.ofMillis(300);
    static final Duration BACKOFF = Duration.ofSeconds(10);

    /**
     * KEYS: 짧은 칸, 24시간 칸. ARGV: 짧은 한도, 짧은 창(ms), 하루 한도, 하루 창(ms).
     * 돌려주는 값: 0 = 통과(둘 다 1 올림), 양수 = 막힘, 그 칸이 비기까지 남은 ms.
     */
    static final String SCRIPT = """
            for i = 1, 2 do
              local used = tonumber(redis.call('get', KEYS[i]) or '0')
              if used >= tonumber(ARGV[i * 2 - 1]) then
                local ttl = redis.call('pttl', KEYS[i])
                if ttl < 0 then
                  redis.call('pexpire', KEYS[i], ARGV[i * 2])
                  ttl = tonumber(ARGV[i * 2])
                end
                return ttl
              end
            end
            for i = 1, 2 do
              if redis.call('incr', KEYS[i]) == 1 then
                redis.call('pexpire', KEYS[i], ARGV[i * 2])
              end
            end
            return 0
            """;

    private final RedissonClient redisson;
    private final ActionLimitProperties props;
    /** 이 시각(System.nanoTime) 전까지는 Redis 를 부르지 않는다. */
    private volatile long skipUntil = 0;

    public ActionLimiter(RedissonClient redisson, ActionLimitProperties props) {
        this.redisson = redisson;
        this.props = props;
    }

    /** 한 번 센다. 한도를 넘었으면 ActionLimitExceededException(429). */
    public void check(ActionType type, Long memberId) {
        if (!props.enabled() || memberId == null) return;
        if (System.nanoTime() - skipUntil < 0) return;
        long waitMs;
        try {
            String base = props.keyPrefix() + "{" + type.name() + ":" + memberId + "}";
            List<Object> keys = List.of(base + ":b", base + ":d");
            Long result = redisson.getScript(StringCodec.INSTANCE).<Long>evalAsync(RScript.Mode.READ_WRITE, SCRIPT,
                            RScript.ReturnType.LONG, keys,
                            String.valueOf(props.burst(type)), String.valueOf(props.burstWindow(type).toMillis()),
                            String.valueOf(props.daily(type)), String.valueOf(DAY.toMillis()))
                    .toCompletableFuture().get(CALL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            waitMs = result == null ? 0 : result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            skipUntil = System.nanoTime() + BACKOFF.toNanos();
            log.warn("횟수 제한 확인 실패(통과시킴) action={} member={} cause={}", type, memberId, e.toString());
            return;
        }
        if (waitMs > 0) {
            long seconds = Math.max(1, (waitMs + 999) / 1000);
            log.warn("횟수 제한 넘음 action={} member={} retryAfter={}s", type, memberId, seconds);
            throw new ActionLimitExceededException(type, seconds);
        }
    }
}
