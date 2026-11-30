package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.post.adap.in.dto.PostDetailsDto;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #402: matching-queue 소비자(마감·완료·만료 이벤트)가 Socket 호출을 subscribe 만 하고 기다리지 않아,
 * Socket 이 실패해도 메시지가 ack 돼 대기실이 영영 안 만들어졌다. 이제 실패하면 예외를 올려 리스너 재시도·DLQ 를 탄다.
 */
class MatchingPostServiceSocketFailureTest {
    private final PostDetailsDto details = new PostDetailsDto("강남역", LocalDateTime.of(2026, 12, 1, 13, 0));

    private static MatchingPostService service(ExchangeFunction f) {
        return new MatchingPostService(WebClient.builder().exchangeFunction(f).build(), "http://socket.invalid", "room-key");
    }

    @Test void socketErrorIsThrownToTheConsumer() {
        var s = service(req -> Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build()));
        assertThrows(RuntimeException.class, () -> s.sendAnnouncement(PostId.of(21L), details, List.of(), List.of()));
    }

    @Test void socketConnectionFailureIsThrownToTheConsumer() {
        var s = service(req -> Mono.error(new java.net.ConnectException("socket down")));
        assertThrows(RuntimeException.class, () -> s.sendAnnouncement(PostId.of(22L), details, List.of(), List.of()));
    }

    @Test void socketThatNeverAnswersFailsInBoundedTime() {
        var s = service(req -> Mono.never());
        long start = System.nanoTime();
        assertThrows(RuntimeException.class, () -> s.sendAnnouncement(PostId.of(23L), details, List.of(), List.of()));
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue(ms < 10_000, "Socket 이 답하지 않을 때 소비자 스레드를 너무 오래 붙잡았다: " + ms + "ms");
    }

    @Test void successReturnsNormally() {
        var s = service(req -> Mono.just(ClientResponse.create(HttpStatus.NO_CONTENT).build()));
        assertDoesNotThrow(() -> s.sendAnnouncement(PostId.of(24L), details, List.of(), List.of()));
    }
}
