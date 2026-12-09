package com.example.timetoeat.global.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * dead-letter 큐(domain-events-dead-letter)에 쌓인 메시지 수를 주기적으로 보고 WARN 로그를 남긴다.
 * 리스너 재시도를 다 써도 실패한 알림·대기실 준비 메시지가 이 큐에 남는데, 지금까지는 관리 화면을 열어야만 알 수 있었다.
 * 로그만 남기므로 돈이 드는 감시 도구가 필요 없다. 서버 로그에서 "dead-letter" 로 찾는다.
 *
 * - 수가 늘었으면 바로 WARN(몇 개가 새로 쌓였는지)
 * - 줄지 않고 남아 있으면 {@link #REMIND_EVERY} 마다 한 번 다시 WARN(같은 로그가 10분마다 쌓이지 않게)
 * - 비면 INFO 한 줄
 * 큐가 없거나 브로커에 닿지 않으면 아무것도 하지 않는다(브로커 장애는 다른 로그가 알린다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeadLetterQueueWatcher {
    static final Duration REMIND_EVERY = Duration.ofHours(24);

    private final AmqpAdmin admin;
    private final Clock clock;

    private long lastCount = 0;
    private Instant lastWarnedAt = Instant.EPOCH;

    /** 한 번 본다. 남긴 WARN 문장(시험용), 남기지 않았으면 빈 값. */
    public synchronized Optional<String> check() {
        Long count = countOrNull();
        if (count == null) return Optional.empty();
        Instant now = clock.instant();
        String warning = null;
        if (count > lastCount) {
            warning = String.format("dead-letter 큐 %s 에 메시지 %d개(새로 %d개). 관리 화면에서 x-exception-message 헤더로 원인을 보고, 고친 뒤 다시 보내세요.",
                    RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, count, count - lastCount);
        } else if (count > 0 && !now.isBefore(lastWarnedAt.plus(REMIND_EVERY))) {
            warning = String.format("dead-letter 큐 %s 에 메시지 %d개가 아직 남아 있어요.", RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, count);
        } else if (count == 0 && lastCount > 0) {
            log.info("dead-letter 큐 {} 가 비었습니다.", RabbitDeadLetterConfig.DEAD_LETTER_QUEUE);
        }
        lastCount = count;
        if (warning == null) return Optional.empty();
        lastWarnedAt = now;
        log.warn(warning);
        return Optional.of(warning);
    }

    private Long countOrNull() {
        try {
            QueueInformation info = admin.getQueueInfo(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE);
            return info == null ? null : (long) info.getMessageCount();
        } catch (RuntimeException e) {
            log.debug("dead-letter 큐 길이를 읽지 못함: {}", e.toString());
            return null;
        }
    }

    // 주기 실행만 끈다(시험은 check() 를 직접 부른다). app.dead-letter.watch-enabled=false
    @Component
    @RequiredArgsConstructor
    @ConditionalOnProperty(name = "app.dead-letter.watch-enabled", havingValue = "true", matchIfMissing = true)
    static class Schedule {
        private final DeadLetterQueueWatcher watcher;

        @Scheduled(initialDelayString = "${app.dead-letter.watch-initial-ms:120000}",
                fixedDelayString = "${app.dead-letter.watch-ms:600000}")
        public void run() {
            watcher.check();
        }
    }
}
