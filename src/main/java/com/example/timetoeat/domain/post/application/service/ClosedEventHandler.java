package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.post.domain.event.PostClosedEvent;
import com.example.timetoeat.global.common.EventHandler;
import com.example.timetoeat.global.util.DomainEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 작성자가 직접 마감한 공고의 대기실을 만든다. */
@Component
@RequiredArgsConstructor
public class ClosedEventHandler implements EventHandler<PostClosedEvent> {

    private final WaitingRoomOpener rooms;

    @Override
    public boolean supports(DomainEvent event) {
        return event instanceof PostClosedEvent;
    }

    @Override
    public void handle(PostClosedEvent event) {
        rooms.open(event.post());
    }
}
