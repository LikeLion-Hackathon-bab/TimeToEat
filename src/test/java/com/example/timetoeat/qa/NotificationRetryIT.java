package com.example.timetoeat.qa;

import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.service.NotificationCommandService;
import com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import com.example.timetoeat.global.config.RabbitDeadLetterConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * #236: 알림 저장이 잠깐 실패하면(DB 연결 끊김 등) 리스너가 다시 시도해야 한다.
 * 예전에는 NotificationEventRecorder 가 예외를 삼켜서 메시지가 정상 처리로 끝나고 알림이 사라졌다.
 * 끝내 실패하는 메시지는 버리지 않고 dead-letter 큐에 남아야 한다.
 */
@DirtiesContext
@TestPropertySource(properties = {
        // 소비자는 남은 메시지를 지운 뒤 purge() 에서 켠다. 뜰 때 켜면 앞 시험의 메시지를 먼저 받는다(#677)
        "spring.rabbitmq.listener.simple.auto-startup=false",
        // 운영 재시도 간격(1·3·9·10초)을 줄여 시험 시간을 아낀다. 횟수(5번)는 운영과 같다
        "spring.rabbitmq.listener.simple.retry.initial-interval=100ms",
        "spring.rabbitmq.listener.simple.retry.max-interval=200ms"
})
class NotificationRetryIT extends QaIntegrationSupport {
    @Autowired AmqpAdmin admin;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired ParticipationUseCase participation;
    @MockitoSpyBean NotificationCommandService notifications;

    @BeforeEach @AfterEach
    void purge() {
        listeners.stop();
        admin.purgeQueue("matching-queue", false);
        admin.purgeQueue("notification-queue", false);
        admin.purgeQueue(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, false);
        // auto-startup=false 라 registry.start() 는 stop() 뒤에 소비자를 켜지 않는다. 하나씩 켠다
        listeners.getListenerContainers().forEach(c -> c.start());
        reset(notifications);
    }

    @Test
    void transientFailureIsRetriedAndEveryoneGetsMatchingNotification() throws Exception {
        AtomicInteger failures = new AtomicInteger();
        // 매칭 완료 알림의 첫 저장만 DB 일시 오류로 실패한다(참여 알림은 다른 길이라 그대로 둔다)
        doAnswer(inv -> {
            if (failures.getAndIncrement() == 0) throw new TransientDataAccessResourceException("db connection lost");
            return inv.callRealMethod();
        }).when(notifications).notify(any(), eq(NotificationType.MATCHING_COMPLETED), any(), any(), any(), any());

        long postId = closePost();

        int count = waitMatched(postId, 3, 20_000);
        System.out.println("QA #236 matching notifications after transient failure = " + count + " / 3");
        assertEquals(3, count, "일시 오류 뒤 다시 시도해서 3명 모두 알림을 받아야 한다");
        assertEquals(0, deadLetters(), "다시 시도로 성공했으니 dead-letter 로 가면 안 된다");
    }

    @Test
    void failureThatNeverRecoversIsKeptInDeadLetterQueue() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(inv -> { calls.incrementAndGet(); throw new TransientDataAccessResourceException("db down"); })
                .when(notifications).notify(any(), eq(NotificationType.MATCHING_COMPLETED), any(), any(), any(), any());

        long postId = closePost();

        long deadline = System.currentTimeMillis() + 20_000;
        while (deadLetters() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(200);
        System.out.println("QA #236 attempts = " + calls.get() + ", dead letters = " + deadLetters());
        assertEquals(1, deadLetters(), "끝내 실패한 알림 이벤트는 dead-letter 큐에 남아야 한다");
        assertEquals(5, calls.get(), "운영과 같이 5번 시도해야 한다");
        assertEquals(0, waitMatched(postId, 1, 500));
    }

    @Test
    void inProcessNotificationIsRetriedAfterTransientFailure() throws Exception {
        // 공고 참여 알림은 브로커를 거치지 않고 앱 안 알림 스레드에서 만든다. 첫 저장만 DB 일시 오류로 실패한다
        AtomicInteger failures = new AtomicInteger();
        doAnswer(inv -> {
            if (failures.getAndIncrement() == 0) throw new TransientDataAccessResourceException("db connection lost");
            return inv.callRealMethod();
        }).when(notifications).notify(any(), eq(NotificationType.ANNOUNCEMENT_JOINED), any(), any(), any(), any());

        var owner = member("모집자");
        var p = openPost(owner, 3);
        participation.apply(new MemberId(member("첫친구").getId()), new PostId(p.getId()));

        long deadline = System.currentTimeMillis() + 10_000;
        int n = 0;
        while (n == 0 && System.currentTimeMillis() < deadline) {
            n = jdbc.queryForObject("select count(*) from notification where type='ANNOUNCEMENT_JOINED' and receiver_id=?",
                    Integer.class, owner.getId());
            Thread.sleep(200);
        }
        System.out.println("QA #236 in-process joined notification after transient failure = " + n + ", attempts = " + failures.get());
        assertEquals(1, n, "일시 오류 뒤 다시 시도해서 모집자가 참여 알림을 받아야 한다");
    }

    /** 2자리 공고를 마감시켜 매칭 완료 이벤트를 발행한다. */
    private long closePost() {
        var owner = member("모집자");
        var p = openPost(owner, 2);
        participation.apply(new MemberId(member("첫친구").getId()), new PostId(p.getId()));
        participation.apply(new MemberId(member("막친구").getId()), new PostId(p.getId()));
        return p.getId();
    }

    private int waitMatched(long postId, int expected, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        int n = 0;
        while (System.currentTimeMillis() < deadline) {
            n = jdbc.queryForObject("select count(*) from notification where type='MATCHING_COMPLETED' and url=?",
                    Integer.class, "/announcement/waiting/" + postId);
            if (n >= expected) break;
            Thread.sleep(200);
        }
        return n;
    }

    private int deadLetters() {
        var info = admin.getQueueInfo(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE);
        return info == null ? 0 : Math.toIntExact(info.getMessageCount());
    }
}
