package com.example.timetoeat.global.config;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.support.converter.MessageConversionException;
import org.springframework.boot.retry.RetryPolicySettings;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 리스너 재시도 분류(AS-2). 운영 설정처럼 Boot 의 재시도 정책에 분류를 얹고, 실제 Spring AMQP 재시도 가로채기로 돌려 본다. */
class RabbitListenerRetryConfigTest {

    private static final Message MESSAGE = new Message("{}".getBytes(), new MessageProperties());

    @Test
    void socketRejectionGoesToDeadLetterAfterOneTry() throws Throwable {
        Run run = listenerThatThrows(wrapped(WebClientResponseException.create(403, "Forbidden", HttpHeaders.EMPTY, new byte[0], null)));
        run.call();
        assertThat(run.attempts).hasValue(1);
        assertThat(run.recovered).hasSize(1);
    }

    @Test
    void unreadableMessageGoesToDeadLetterAfterOneTry() throws Throwable {
        Run run = listenerThatThrows(wrapped(new MessageConversionException("형식이 다름")));
        run.call();
        assertThat(run.attempts).hasValue(1);
        assertThat(run.recovered).hasSize(1);
    }

    @Test
    void socketDownOrBusyIsRetriedFiveTimesThenDeadLettered() throws Throwable {
        for (RuntimeException e : List.of(
                WebClientResponseException.create(503, "Unavailable", HttpHeaders.EMPTY, new byte[0], null),
                WebClientResponseException.create(429, "Too Many", HttpHeaders.EMPTY, new byte[0], null),
                new WebClientRequestException(new java.net.ConnectException("refused"), org.springframework.http.HttpMethod.POST,
                        URI.create("http://socket:3000/api/announcement/1"), HttpHeaders.EMPTY),
                new IllegalStateException("DB 잠금 대기 시간 초과"))) {
            Run run = listenerThatThrows(wrapped(e));
            run.call();
            assertThat(run.attempts).as(e.toString()).hasValue(5);
            assertThat(run.recovered).hasSize(1);
        }
    }

    @Test
    void successIsNotTouched() throws Throwable {
        Run run = listenerThatThrows(null);
        run.call();
        assertThat(run.attempts).hasValue(1);
        assertThat(run.recovered).isEmpty();
    }

    @Test
    void classifierLooksThroughTheWholeCauseChain() {
        assertThat(RabbitListenerRetryConfig.worthRetrying(new RuntimeException(new RuntimeException(
                WebClientResponseException.create(400, "Bad", HttpHeaders.EMPTY, new byte[0], null))))).isFalse();
        assertThat(RabbitListenerRetryConfig.worthRetrying(new RuntimeException("x"))).isTrue();
        RuntimeException loop = new RuntimeException("a");
        RuntimeException other = new RuntimeException("b", loop);
        loop.initCause(other);
        assertThat(RabbitListenerRetryConfig.worthRetrying(loop)).isTrue();
    }

    @Test
    void customizerOnlyAddsTheClassifier() {
        RetryPolicySettings settings = new RetryPolicySettings();
        new RabbitListenerRetryConfig().listenerRetryClassifier().customize(settings);
        assertThat(settings.getExceptionPredicate()).isNotNull();
        assertThat(settings.getMaxRetries()).isEqualTo(RetryPolicySettings.DEFAULT_MAX_RETRIES);
    }

    private static RuntimeException wrapped(RuntimeException cause) {
        return cause == null ? null : new ListenerExecutionFailedException("리스너 실패", cause, MESSAGE);
    }

    /** application-prod.yml 과 같은 횟수(처음 1번 + 다시 4번), 시험이라 기다림만 짧게. */
    private static Run listenerThatThrows(RuntimeException failure) {
        RetryPolicySettings settings = new RetryPolicySettings();
        settings.setMaxRetries(4L);
        settings.setDelay(Duration.ofMillis(1));
        settings.setMultiplier(1.0);
        settings.setMaxDelay(Duration.ofMillis(1));
        new RabbitListenerRetryConfig().listenerRetryClassifier().customize(settings);
        Run run = new Run(failure);
        run.interceptor = RetryInterceptorBuilder.stateless()
                .retryPolicy(settings.createRetryPolicy())
                .recoverer((message, cause) -> run.recovered.add(message))
                .build();
        return run;
    }

    private static final class Run {
        final RuntimeException failure;
        final AtomicInteger attempts = new AtomicInteger();
        final List<Message> recovered = new ArrayList<>();
        MethodInterceptor interceptor;

        Run(RuntimeException failure) { this.failure = failure; }

        void call() throws Throwable {
            interceptor.invoke(new MethodInvocation() {
                @Override public Method getMethod() { return null; }
                @Override public Object[] getArguments() { return new Object[]{null, MESSAGE}; }
                @Override public Object proceed() {
                    attempts.incrementAndGet();
                    if (failure != null) throw failure;
                    return null;
                }
                @Override public Object getThis() { return null; }
                @Override public AccessibleObject getStaticPart() { return null; }
            });
        }
    }
}
