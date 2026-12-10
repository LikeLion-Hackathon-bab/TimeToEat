package com.example.timetoeat.qa;

import com.example.timetoeat.global.config.RabbitDeadLetterConfig;
import org.aopalliance.aop.Advice;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 앱 설정(application-prod.yml 재시도 + 분류 + dead-letter 복구)이 리스너 컨테이너에 들어가는지 본다(AS-2).
 * Socket 이 400 으로 거절한 메시지는 다시 하지 않고 한 번 만에 dead-letter 큐로 간다.
 */
class ListenerRetryClassificationIT extends QaIntegrationSupport {

    @Autowired SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory;
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;

    @Test
    void socketRejectedEventIsDeadLetteredWithoutRetrying() throws Throwable {
        admin.purgeQueue(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, false);
        Advice[] chain = rabbitListenerContainerFactory.getAdviceChain();
        assertThat(chain).as("listener retry is on (application-prod.yml)").isNotEmpty();
        MethodInterceptor retry = (MethodInterceptor) chain[0];

        String marker = UUID.randomUUID().toString();
        Message message = new Message(marker.getBytes(StandardCharsets.UTF_8), new MessageProperties());
        AtomicInteger attempts = new AtomicInteger();
        retry.invoke(new MethodInvocation() {
            @Override public Method getMethod() { return null; }
            @Override public Object[] getArguments() { return new Object[]{null, message}; }
            @Override public Object proceed() {
                attempts.incrementAndGet();
                throw new ListenerExecutionFailedException("Socket 거절",
                        WebClientResponseException.create(400, "Bad Request", HttpHeaders.EMPTY, new byte[0], null), message);
            }
            @Override public Object getThis() { return null; }
            @Override public AccessibleObject getStaticPart() { return null; }
        });

        assertThat(attempts).hasValue(1);
        Message dead = rabbit.receive(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, 5_000);
        assertThat(dead).isNotNull();
        assertThat(new String(dead.getBody(), StandardCharsets.UTF_8)).isEqualTo(marker);
        assertThat(dead.getMessageProperties().getHeaders()).containsKey("x-exception-message");
    }
}
