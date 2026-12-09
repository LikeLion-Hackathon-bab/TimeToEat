package com.example.timetoeat.qa;

import com.example.timetoeat.global.config.DeadLetterQueueWatcher;
import com.example.timetoeat.global.config.RabbitDeadLetterConfig;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** 실제 RabbitMQ 의 dead-letter 큐 길이를 읽어 경고하는지 본다. */
class DeadLetterQueueWatcherIT extends QaIntegrationSupport {

    @Autowired DeadLetterQueueWatcher appWatcher;
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;

    @Test
    void warnsWithTheRealQueueLength() throws Exception {
        assertThat(appWatcher).isNotNull();
        // 앱의 주기 실행과 상태가 섞이지 않게 같은 설정으로 새로 만든다
        DeadLetterQueueWatcher watcher = new DeadLetterQueueWatcher(admin, java.time.Clock.systemUTC());
        admin.purgeQueue(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, false);
        rabbit.convertAndSend(RabbitDeadLetterConfig.DEAD_LETTER_EXCHANGE, RabbitDeadLetterConfig.DEAD_LETTER_KEY, "a");
        rabbit.convertAndSend(RabbitDeadLetterConfig.DEAD_LETTER_EXCHANGE, RabbitDeadLetterConfig.DEAD_LETTER_KEY, "b");
        for (int i = 0; i < 50 && admin.getQueueInfo(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE).getMessageCount() < 2; i++) {
            Thread.sleep(100);
        }
        assertThat(watcher.check()).hasValueSatisfying(w -> assertThat(w).contains("2개(새로 2개)"));
        admin.purgeQueue(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, false);
        assertThat(watcher.check()).isEmpty();
    }
}
