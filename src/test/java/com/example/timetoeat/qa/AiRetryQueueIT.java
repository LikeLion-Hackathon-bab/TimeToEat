package com.example.timetoeat.qa;

import com.example.timetoeat.infra.ai.retry.AiInferRequestMessage;
import com.example.timetoeat.infra.ai.retry.AiRetryConfig;
import com.example.timetoeat.infra.ai.retry.AiRetryConsumer;
import com.example.timetoeat.infra.ai.retry.AiRetryProducer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * app.rabbitmq.enabled=true 로 켜도 앱이 뜬다(전에는 RabbitMessageConfig 와 RabbitMqConfig 가
 * messageConverter·rabbitTemplate 이름이 겹쳐 시작에 실패). 재시도 메시지에는 로컬 경로가 아니라 사진 주소가 실린다.
 */
@TestPropertySource(properties = "app.rabbitmq.enabled=true")
class AiRetryQueueIT extends QaIntegrationSupport {
    @Autowired ApplicationContext context;
    @Autowired AiRetryProducer producer;
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;

    @Test
    void retryBeansStartAndMessageCarriesImageUrl() {
        assertNotNull(context.getBean(AiRetryConsumer.class));
        admin.declareQueue(new org.springframework.amqp.core.Queue(AiRetryConfig.QUEUE, true));
        admin.purgeQueue(AiRetryConfig.QUEUE, false);

        producer.sendInfer(11L, 5L, "https://cdn.example.invalid/a.jpg", LocalDateTime.of(2026, 11, 29, 12, 0));

        Object received = rabbit.receiveAndConvert(AiRetryConfig.QUEUE, 5000,
                org.springframework.core.ParameterizedTypeReference.forType(AiInferRequestMessage.class));
        assertInstanceOf(AiInferRequestMessage.class, received);
        var msg = (AiInferRequestMessage) received;
        assertEquals(11L, msg.getArticleId());
        assertEquals("https://cdn.example.invalid/a.jpg", msg.getImageUrl());
    }
}
