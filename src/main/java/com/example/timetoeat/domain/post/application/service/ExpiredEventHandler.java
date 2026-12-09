package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.global.common.EventHandler;
import com.example.timetoeat.global.util.DomainEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 모집 시간이 끝난 공고의 대기실을 만든다. 참여자 없이 만료된 공고는 CLOSED만 하고 대기실을 만들지 않는다.
 * 작성자 혼자인 방은 대기실 목록(PostRepository.findWaitingRooms: 참여 행 필요)에도 안 보인다. 작성자에게는 함께할 사람을
 * 찾지 못했다는 알림만 간다(NotificationEventRecorder, #501). 기다리던 승인제 신청은 만료 트랜잭션에서 닫고 신청자에게 알린다.
 */
@Component
@RequiredArgsConstructor
public class ExpiredEventHandler implements EventHandler<PostExpiredEvent> {

    private final WaitingRoomOpener rooms;

    @Override
    public boolean supports(DomainEvent event) {
        return event instanceof PostExpiredEvent;
    }

    @Override
    public void handle(PostExpiredEvent event) {
        rooms.openIfAnyoneJoined(event.post());
    }
}
