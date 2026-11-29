package com.example.timetoeat.global.config;

import com.example.timetoeat.infra.ai.AiProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;

/** Socket 서버가 요청을 받고 답하지 않아도 Spring 의 Socket 호출은 정해진 시간 안에 실패한다. */
class DefaultWebClientTimeoutTest {
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) server.stop(0);
    }

    @Test
    void hangingSocketServerTimesOut() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            try { release.await(); } catch (InterruptedException ignored) { }
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();

        var client = new WebClientConfig(new AiProperties(null, null, null, null, null)).defaultWebClient(300);
        long start = System.nanoTime();
        assertThrows(Exception.class, () -> client.post()
                .uri("http://127.0.0.1:" + server.getAddress().getPort() + "/api/announcement/1")
                .retrieve().toBodilessEntity()
                .block(Duration.ofSeconds(10)));   // 시간 제한이 없으면 여기서 10초 뒤 IllegalStateException
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(tookMs < 3000, "응답 제한 300ms 인데 " + tookMs + "ms 걸림");
    }
}
