package com.example.timetoeat.domain.notification.listener;

import com.example.timetoeat.domain.notification.event.NotificationEvents.DurableNotice;
import com.example.timetoeat.global.event.AfterCommitPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 꼭 가야 하는 알림 사건(약속 확정·취소, 공고 취소)을 발생 트랜잭션 안에서 domain_event_outbox 에 저장한다(#564).
 * 커밋되면 브로커로 나가고 notification-queue 소비자(NotificationEventRecorder)가 알림을 만든다.
 * 예전에는 메모리 스레드 풀(NotificationTriggerListener)만 거쳐 서버가 죽으면 큐에 있던 알림이 사라졌다.
 *
 * 발행하는 서비스는 ApplicationEventPublisher 로 사건만 알린다. 어디로 어떻게 보낼지는 알림 쪽이 정한다.
 * {@code @EventListener}(동기)라서 발생 트랜잭션에 참여한다: 롤백되면 outbox 행도 없다.
 */
@Component
@RequiredArgsConstructor
public class DurableNoticeOutboxBridge {

    private final AfterCommitPublisher publisher;

    @EventListener
    public void on(DurableNotice notice) {
        publisher.publish(notice);
    }
}
