package com.example.timetoeat.qa;

import com.example.timetoeat.global.config.RabbitDeadLetterConfig;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * RabbitMQ 소비자를 켠 통합 시험 공통 설정. 큐로 가는 알림(매칭 완료, 약속 확정·취소, 공고 취소, #564)을 끝까지 본다.
 * 다른 시험 클래스와 큐를 나눠 소비하지 않게 클래스가 끝나면 컨텍스트를 닫고, 시험마다 남은 메시지를 지운다.
 */
@DirtiesContext
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=true")
public abstract class QaQueueListenerSupport extends QaIntegrationSupport {
    @Autowired protected AmqpAdmin amqpAdmin;
    @Autowired protected RabbitListenerEndpointRegistry rabbitListeners;

    @BeforeEach
    void purgeQueues() {
        rabbitListeners.stop();
        amqpAdmin.purgeQueue("notification-queue", false);
        amqpAdmin.purgeQueue("matching-queue", false);
        amqpAdmin.purgeQueue(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, false);
        rabbitListeners.start();
    }
}
