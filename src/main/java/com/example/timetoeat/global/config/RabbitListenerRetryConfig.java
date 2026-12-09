package com.example.timetoeat.global.config;

import org.springframework.boot.rabbitmq.autoconfigure.RabbitListenerRetrySettingsCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 리스너 재시도(application-prod.yml, 5번 약 23초)에서 다시 해도 결과가 같은 실패는 바로 dead-letter 큐로 보낸다.
 * 큐마다 소비자가 1개라 재시도하는 동안 같은 큐의 다른 메시지가 기다린다. 그래서 고칠 수 없는 실패로 23초를 쓰면
 * 그 사이 마감된 다른 공고의 대기실 준비·알림이 늦어졌다.
 *
 * 바로 보내는 것:
 * - 메시지를 객체로 바꾸지 못함(형식이 다른 메시지). Spring AMQP 의 ConditionalRejectingErrorHandler 가 치명적으로 보는 예외와 같다.
 * - Socket 이 4xx 로 거절함(키 불일치 403, 값 거부 400 등). 단 408·425·429 는 기다리면 될 수 있어 다시 한다.
 * 그 밖(연결 실패·시간 초과·5xx·DB 잠금 등)은 전처럼 다시 한다. 다 써도 실패하면 dead-letter 큐에 남는 것은 같다.
 */
@Configuration
public class RabbitListenerRetryConfig {

    private static final Set<Integer> RETRYABLE_CLIENT_ERRORS = Set.of(408, 425, 429);

    @Bean
    public RabbitListenerRetrySettingsCustomizer listenerRetryClassifier() {
        return settings -> settings.setExceptionPredicate(RabbitListenerRetryConfig::worthRetrying);
    }

    /** 원인 사슬에 다시 해도 같은 실패가 하나라도 있으면 false. 리스너 예외는 ListenerExecutionFailedException 으로 감싸져 온다. */
    static boolean worthRetrying(Throwable failure) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        for (Throwable t = failure; t != null && seen.put(t, Boolean.TRUE) == null; t = t.getCause()) {
            if (isDeterministic(t)) return false;
        }
        return true;
    }

    private static boolean isDeterministic(Throwable t) {
        if (t instanceof org.springframework.amqp.support.converter.MessageConversionException
                || t instanceof org.springframework.messaging.converter.MessageConversionException
                || t instanceof org.springframework.messaging.handler.invocation.MethodArgumentResolutionException
                || t instanceof NoSuchMethodException
                || t instanceof ClassCastException) {
            return true;
        }
        if (t instanceof WebClientResponseException http) {
            int status = http.getStatusCode().value();
            return status >= 400 && status < 500 && !RETRYABLE_CLIENT_ERRORS.contains(status);
        }
        return false;
    }
}
