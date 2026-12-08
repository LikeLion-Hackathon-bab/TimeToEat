package com.example.timetoeat.global.event;

import com.example.timetoeat.global.util.DomainEvent;
import lombok.extern.slf4j.Slf4j;
import com.rabbitmq.client.ShutdownSignalException;
import org.springframework.amqp.AmqpAuthenticationException;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.DefaultJacksonJavaTypeMapper;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.example.timetoeat.global.config.RabbitMqConfig.DOMAIN_EVENTS_EXCHANGE;

/**
 * 도메인 이벤트를 트랜잭션 커밋 뒤에만 브로커로 보낸다.
 * 커밋 전에 보내면 소비자가 아직 커밋되지 않은 참여 행을 못 본 채 Socket 방을 만들고(첫 요청만 반영),
 * 커밋이 실패해도 이벤트는 이미 나간 상태가 된다.
 *
 * 이벤트는 먼저 같은 트랜잭션 안에서 domain_event_outbox 표에 저장한다. 커밋 뒤 브로커로 보내고,
 * 브로커가 받았다고 확인(publisher confirm)하면 그 행을 지운다. 브로커가 멈춰서 못 보낸 행은 남아 있다가
 * {@link #relay()} 가 주기적으로 오래된 것부터 다시 보낸다. 서버를 다시 켜도 행이 남아 있으니 이어서 보낸다.
 * (예전에는 발행이 실패하면 로그만 남기고 버려서, 브로커가 멈춘 동안 마감된 공고의 매칭 완료 알림이 영영 없었다.)
 *
 * 같은 이벤트가 두 번 나갈 수 있다(보낸 직후 행 삭제 전에 서버가 죽는 경우 등). 소비자는 이미 중복에 안전하다:
 * 알림은 dedup_key 유일 제약, 대기실 준비는 Socket 쪽에서 같은 방이면 다시 만들지 않는다.
 *
 * 발행은 요청 스레드가 아니라 전용 단일 스레드에서 한다(R18-1: 브로커가 멈추면 마감 참여 응답이 20초 넘게 걸렸다).
 * 바로 보내기와 다시 보내기가 같은 스레드에서 돌아서 둘이 동시에 같은 행을 보내지 않는다.
 * 서버 한 대 기준이다. 여러 대로 늘리면 다시 보내기 조회에 행 잠금(FOR UPDATE SKIP LOCKED)이 필요하다.
 *
 * 다시 보내기는 브로커 연결이 안 될 때만 멈춘다. 그 행만 실패하면(#402) 건너뛰고 다음 행을 보낸다. 예전에는 첫 실패에서 멈춰
 * 계속 실패하는 행 하나가 뒤의 모든 이벤트를 막았다. 건너뛴 행은 지우지 않고 다음 차례에 다시 시도하며,
 * {@link #ALERT_ATTEMPTS}번째와 그 뒤 100번마다 ERROR 로그를 남긴다.
 */
@Slf4j
@Component
public class AfterCommitPublisher implements DisposableBean {
    static final int QUEUE_CAPACITY = 1_000;
    private static final int RELAY_BATCH = 100;
    static final int ALERT_ATTEMPTS = 10;
    /** 종료 때 남은 발행을 기다리는 시간. 종료 시간 합(ShutdownBudgetTest)에 들어간다. */
    public static final int SHUTDOWN_WAIT_SECONDS = 5;

    private enum Result { SENT, ROW_FAILED, BROKER_DOWN }

    private final RabbitTemplate rabbitTemplate;
    private final DomainEventOutboxRepository outbox;
    private final ExecutorService executor;
    private final long confirmTimeoutMs;
    private final long relayDelayMs;
    private final boolean relayEnabled;
    private final AtomicBoolean relayQueued = new AtomicBoolean();
    /** 브로커에 마지막으로 연결하지 못한 시각. 그 직후에는 바로 보내기를 건너뛰고 다시 보내기에 맡긴다(건마다 연결 제한 시간을 기다리지 않게). */
    private volatile long lastFailureAtMs;

    public AfterCommitPublisher(RabbitTemplate rabbitTemplate,
                                DomainEventOutboxRepository outbox,
                                @Value("${app.rabbitmq.confirm-timeout-ms:5000}") long confirmTimeoutMs,
                                @Value("${app.event-outbox.relay-delay-ms:10000}") long relayDelayMs,
                                @Value("${app.event-outbox.relay-enabled:true}") boolean relayEnabled) {
        this.rabbitTemplate = rabbitTemplate;
        this.outbox = outbox;
        this.confirmTimeoutMs = confirmTimeoutMs;
        this.relayDelayMs = relayDelayMs;
        this.relayEnabled = relayEnabled;
        AtomicInteger seq = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(QUEUE_CAPACITY),
                r -> {
                    Thread t = new Thread(r, "domain-event-publisher-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** 호출한 트랜잭션 안에서 이벤트를 저장한다. 트랜잭션이 롤백되면 이벤트도 같이 사라진다. */
    public void publish(DomainEvent event) {
        Message message = rabbitTemplate.getMessageConverter().toMessage(event, new MessageProperties());
        Object typeId = message.getMessageProperties().getHeaders().get(DefaultJacksonJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME);
        DomainEventOutbox row = outbox.save(new DomainEventOutbox(event.getRoutingKey(), String.valueOf(typeId),
                new String(message.getBody(), StandardCharsets.UTF_8), LocalDateTime.now()));
        Long id = row.getId();
        String routingKey = event.getRoutingKey();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(id, routingKey, message);
                }
            });
        } else {
            dispatch(id, routingKey, message);
        }
    }

    private void dispatch(Long id, String routingKey, Message message) {
        try {
            executor.execute(() -> {
                if (brokerRecentlyFailed()) return; // 행은 남아 있다. 다시 보내기가 순서대로 보낸다
                if (!outbox.existsById(id)) return; // 다시 보내기가 먼저 보냈다
                trySend(id, routingKey, message, 1);
            });
        } catch (RejectedExecutionException e) {
            log.warn("도메인 이벤트 발행 대기열이 가득 참. 저장된 이벤트는 다시 보내기가 보낸다: {} #{}", routingKey, id);
        }
    }

    /** 못 보낸 이벤트를 다시 보낸다. 실제 작업은 발행 스레드에서 한다(스케줄러 스레드를 붙잡지 않는다). */
    @Scheduled(fixedDelayString = "${app.event-outbox.relay-delay-ms:10000}",
            initialDelayString = "${app.event-outbox.relay-delay-ms:10000}")
    public void relay() {
        if (!relayEnabled || !relayQueued.compareAndSet(false, true)) return;
        try {
            executor.execute(this::drain);
        } catch (RejectedExecutionException e) {
            relayQueued.set(false);
        }
    }

    private void drain() {
        try {
            long after = 0; // 건너뛴 행을 같은 차례에 다시 읽지 않게 id 순으로 넘어간다
            while (true) {
                List<DomainEventOutbox> rows = outbox.findTop100ByIdGreaterThanOrderByIdAsc(after);
                for (DomainEventOutbox row : rows) {
                    after = row.getId();
                    if (send(row) == Result.BROKER_DOWN) return; // 브로커가 아직 멈춤. 다음 차례에
                }
                if (rows.size() < RELAY_BATCH) return;
            }
        } catch (RuntimeException e) {
            log.warn("도메인 이벤트 다시 보내기 실패(다음 차례에 다시): {}", e.getMessage());
        } finally {
            relayQueued.set(false);
        }
    }

    private Result send(DomainEventOutbox row) {
        Message message;
        try {
            message = toMessage(row);
        } catch (RuntimeException e) {
            return failed(row.getId(), row.getRoutingKey(), row.getAttempts() + 1, e);
        }
        return trySend(row.getId(), row.getRoutingKey(), message, row.getAttempts() + 1);
    }

    /** @param attempt 이번 시도가 몇 번째인지(실패 기록 뒤 attempts 값) */
    private Result trySend(Long id, String routingKey, Message message, int attempt) {
        try {
            rabbitTemplate.invoke(ops -> {
                ops.send(DOMAIN_EVENTS_EXCHANGE, routingKey, message);
                ops.waitForConfirmsOrDie(confirmTimeoutMs); // 브로커가 받았다고 확인한 뒤에만 지운다
                return null;
            });
        } catch (RuntimeException e) {
            return failed(id, routingKey, attempt, e);
        }
        lastFailureAtMs = 0;
        try {
            outbox.deleteSent(id);
        } catch (RuntimeException e) {
            log.warn("보낸 이벤트 행 삭제 실패 #{}(다시 보내질 수 있음, 소비자는 중복에 안전): {}", id, e.getMessage());
        }
        return Result.SENT;
    }

    private Result failed(Long id, String routingKey, int attempt, RuntimeException e) {
        boolean brokerDown = brokerDown(e);
        if (brokerDown) lastFailureAtMs = System.currentTimeMillis();
        if (!brokerDown && attempt >= ALERT_ATTEMPTS && (attempt == ALERT_ATTEMPTS || attempt % 100 == 0)) {
            log.error("도메인 이벤트 #{} {} 가 {}번 실패. 건너뛰고 계속 다시 시도한다. 원인을 확인할 것: {}", id, routingKey, attempt, e.toString());
        } else {
            log.warn("도메인 이벤트 발행 실패. 저장해 두고 다시 보낸다: {} #{} {}", routingKey, id, e.getMessage());
        }
        try {
            outbox.recordFailure(id, truncate(e.getClass().getSimpleName() + ": " + e.getMessage()));
        } catch (RuntimeException dbError) {
            log.warn("발행 실패 기록 못 함 #{}: {}", id, dbError.getMessage());
        }
        return brokerDown ? Result.BROKER_DOWN : Result.ROW_FAILED;
    }

    /**
     * 브로커 자체가 안 되는 실패인지. 이때는 뒤 행도 똑같이 실패하니 멈추고 다음 차례에 다시 한다.
     * 채널만 닫힌 경우(그 메시지를 브로커가 거절함 등)는 연결이 살아 있으니 그 행만의 실패로 본다.
     */
    static boolean brokerDown(RuntimeException e) {
        if (e instanceof AmqpConnectException) {
            return !(e.getCause() instanceof ShutdownSignalException s) || s.isHardError();
        }
        return e instanceof AmqpIOException || e instanceof AmqpTimeoutException || e instanceof AmqpAuthenticationException;
    }

    private boolean brokerRecentlyFailed() {
        long at = lastFailureAtMs;
        return at != 0 && System.currentTimeMillis() - at < relayDelayMs;
    }

    static Message toMessage(DomainEventOutbox row) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setHeader(DefaultJacksonJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME, row.getTypeId());
        return new Message(row.getPayload().getBytes(StandardCharsets.UTF_8), props);
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 500 ? s : s.substring(0, 500);
    }

    /** 종료 시 남은 발행을 잠깐 마저 보낸다. 못 보낸 이벤트는 표에 남아 다음 기동 때 다시 보낸다. */
    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
            int left = executor.shutdownNow().size();
            log.warn("종료 중 보내지 못한 도메인 이벤트 {}건은 다음 기동 때 다시 보낸다", left);
        }
    }
}
