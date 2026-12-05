package com.example.timetoeat.domain.post.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 대기실 나가기 알림은 Socket 이 다시 뜨는 몇 초 동안 사라지지 않게 다시 보낸다. 4xx 는 다시 보내지 않는다. */
class MatchingPostServiceLeaveRetryTest {

    private static MatchingPostService service(AtomicInteger calls, HttpStatus... answers) {
        return new MatchingPostService(WebClient.builder().exchangeFunction(req -> {
            int n = calls.getAndIncrement();
            HttpStatus s = answers[Math.min(n, answers.length - 1)];
            return s == null ? Mono.error(new java.net.ConnectException("socket restarting"))
                    : Mono.just(ClientResponse.create(s).build());
        }).build(), "http://socket.invalid", "room-key");
    }

    private static void awaitCalls(AtomicInteger calls, int n) throws InterruptedException {
        long end = System.currentTimeMillis() + 8_000;
        while (calls.get() < n && System.currentTimeMillis() < end) Thread.sleep(50);
    }

    @Test void connectionRefusedThenSuccessIsRetried() throws Exception {
        var calls = new AtomicInteger();
        service(calls, null, HttpStatus.NO_CONTENT).leaveAnnouncement(1, 2, false);
        awaitCalls(calls, 2);
        assertEquals(2, calls.get());
    }

    @Test void serverErrorIsRetried() throws Exception {
        var calls = new AtomicInteger();
        service(calls, HttpStatus.BAD_GATEWAY, HttpStatus.NO_CONTENT).leaveInvitation(3, 4);
        awaitCalls(calls, 2);
        assertEquals(2, calls.get());
    }

    @Test void clientErrorIsNotRetried() throws Exception {
        var calls = new AtomicInteger();
        service(calls, HttpStatus.FORBIDDEN).leaveAnnouncement(5, 6, true);
        Thread.sleep(2_500);
        assertEquals(1, calls.get());
    }

    @Test void retryableErrors() {
        assertTrue(MatchingPostService.retryableLeaveError(new java.util.concurrent.TimeoutException()));
        assertFalse(MatchingPostService.retryableLeaveError(new IllegalStateException()));
    }
}
