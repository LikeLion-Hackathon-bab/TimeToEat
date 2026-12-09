package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.global.common.EventHandler;
import com.example.timetoeat.global.util.DomainEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 인원이 차서 마감된 공고의 대기실을 만든다. */
@Component
@RequiredArgsConstructor
public class CompletedEventHandler implements EventHandler<PostCompletedEvent> {

    private final WaitingRoomOpener rooms;

    @Override
    public boolean supports(DomainEvent event) {
        return event instanceof PostCompletedEvent;
    }

    @Override
    public void handle(PostCompletedEvent event) {
        rooms.open(event.post());
    }
}
