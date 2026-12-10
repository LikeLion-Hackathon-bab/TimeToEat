package com.example.timetoeat.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeadLetterQueueWatcherTest {

    private final AmqpAdmin admin = mock(AmqpAdmin.class);
    private Instant now = Instant.parse("2026-12-10T00:00:00Z");
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    private final DeadLetterQueueWatcher watcher = new DeadLetterQueueWatcher(admin, clock);

    private void queueHas(int n) {
        when(admin.getQueueInfo(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE))
                .thenReturn(new QueueInformation(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, n, 0));
    }

    @Test
    void emptyQueueStaysQuiet() {
        queueHas(0);
        assertThat(watcher.check()).isEmpty();
        assertThat(watcher.check()).isEmpty();
    }

    @Test
    void warnsWhenMessagesPileUpAndSaysHowManyAreNew() {
        queueHas(2);
        assertThat(watcher.check()).hasValueSatisfying(w -> assertThat(w).contains("2개(새로 2개)"));
        queueHas(5);
        assertThat(watcher.check()).hasValueSatisfying(w -> assertThat(w).contains("5개(새로 3개)"));
    }

    @Test
    void sameCountIsRemindedOnceADayNotEveryCheck() {
        queueHas(3);
        assertThat(watcher.check()).isPresent();
        now = now.plus(Duration.ofMinutes(10));
        assertThat(watcher.check()).isEmpty();
        now = now.plus(Duration.ofHours(23));
        assertThat(watcher.check()).isEmpty();
        now = now.plus(Duration.ofHours(1));
        assertThat(watcher.check()).hasValueSatisfying(w -> assertThat(w).contains("3개가 아직 남아"));
    }

    @Test
    void afterBeingEmptiedNewMessagesWarnAgain() {
        queueHas(1);
        assertThat(watcher.check()).isPresent();
        queueHas(0);
        assertThat(watcher.check()).isEmpty();
        now = now.plus(Duration.ofMinutes(10));
        queueHas(1);
        assertThat(watcher.check()).hasValueSatisfying(w -> assertThat(w).contains("1개(새로 1개)"));
    }

    @Test
    void missingQueueOrBrokerDownIsIgnored() {
        when(admin.getQueueInfo(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE)).thenReturn(null);
        assertThat(watcher.check()).isEmpty();
        when(admin.getQueueInfo(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE)).thenThrow(new AmqpConnectException(new RuntimeException("down")));
        assertThat(watcher.check()).isEmpty();
    }
}
