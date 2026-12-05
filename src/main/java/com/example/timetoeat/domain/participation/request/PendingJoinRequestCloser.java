package com.example.timetoeat.domain.participation.request;

import com.example.timetoeat.domain.notification.event.NotificationEvents;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 모집이 끝난 공고에서 기다리던 승인제 신청을 닫고 신청자에게 알린다(알림은 커밋 뒤 발송).
 * 작성자가 직접 마감할 때(#478)와 모집 시간이 끝나 만료될 때(#501) 같은 규칙을 쓴다.
 * 공고 행을 잠근 트랜잭션 안에서 부른다(승인·신청과 엇갈리지 않게).
 */
@Component
@RequiredArgsConstructor
public class PendingJoinRequestCloser {

    private final JoinRequestRepository joinRequests;
    private final ApplicationEventPublisher events;

    /** 닫은 신청 수. timeUp 이면 모집 시간이 끝나 닫혔다고 안내한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int closeAll(Long postId, String location, boolean timeUp, LocalDateTime now) {
        var pending = joinRequests.findByPostAndStatus(postId, JoinRequestStatus.PENDING);
        for (var request : pending) {
            request.decide(JoinRequestStatus.REJECTED, now);
            events.publishEvent(new NotificationEvents.JoinClosed(
                    postId, request.getId(), request.getMember().getId(), location, timeUp));
        }
        return pending.size();
    }
}
