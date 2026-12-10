package com.example.timetoeat.global.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Map;

/**
 * 회원별 쓰기 횟수 제한 설정.
 * - enabled: false 면 세지 않는다(시험 프로필·부하 측정용). 환경값 ACTION_LIMIT_ENABLED.
 * - limits: 동작별 한도를 바꿀 때만 적는다. 예) app.action-limit.limits.comment.burst=30
 *   적지 않은 값은 ActionType 의 기본값을 쓴다.
 * - key-prefix: Redis 키 앞부분. 통합 시험은 컨텍스트마다 회원 id 가 1부터 다시 시작해 다른 값을 쓴다.
 */
@ConfigurationProperties(prefix = "app.action-limit")
public record ActionLimitProperties(@DefaultValue("true") boolean enabled, Map<ActionType, Limit> limits,
                                    @DefaultValue("rl:") String keyPrefix) {

    public record Limit(Integer burst, Duration burstWindow, Integer daily) {}

    public int burst(ActionType type) {
        Limit l = override(type);
        return l != null && l.burst() != null ? l.burst() : type.getBurst();
    }

    public Duration burstWindow(ActionType type) {
        Limit l = override(type);
        return l != null && l.burstWindow() != null ? l.burstWindow() : type.getBurstWindow();
    }

    public int daily(ActionType type) {
        Limit l = override(type);
        return l != null && l.daily() != null ? l.daily() : type.getDaily();
    }

    private Limit override(ActionType type) {
        return limits == null ? null : limits.get(type);
    }
}
