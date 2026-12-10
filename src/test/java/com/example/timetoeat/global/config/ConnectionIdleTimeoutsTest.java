package com.example.timetoeat.global.config;

import com.example.timetoeat.infra.ai.AiProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.redisson.config.Config;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** PB-1·PB-3·PB-5: 연결 유지 시간과 풀 크기 설정. */
class ConnectionIdleTimeoutsTest {
    /** Caddy reverse_proxy 의 쉬는 연결 유지 기본값. */
    private static final Duration CADDY_KEEPALIVE = Duration.ofMinutes(2);

    private ServerSocket server;
    private WebClientConfig config;

    @AfterEach
    void stop() throws Exception {
        if (server != null) server.close();
        if (config != null) config.closeOutboundPool();
    }

    @Test
    void tomcatKeepsIdleConnectionsLongerThanCaddy() {
        var app = new YamlPropertiesFactoryBean();
        app.setResources(new FileSystemResource("src/main/resources/application.yml"));
        String v = app.getObject().getProperty("server.tomcat.keep-alive-timeout");
        assertThat(v).as("server.tomcat.keep-alive-timeout").isNotNull();
        assertThat(DurationStyle.detectAndParse(v)).isGreaterThan(CADDY_KEEPALIVE);
    }

    /** 요청마다 200 을 답하고 연결은 열어 두는 HTTP 서버. 받은 연결 수를 센다. */
    private AtomicInteger keepAliveServer() throws Exception {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        AtomicInteger accepted = new AtomicInteger();
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    accepted.incrementAndGet();
                    Thread w = new Thread(() -> serve(s));
                    w.setDaemon(true);
                    w.start();
                } catch (Exception ignored) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return accepted;
    }

    private static void serve(Socket s) {
        try (s; var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
             OutputStream out = s.getOutputStream()) {
            String line;
            while ((line = in.readLine()) != null) {
                if (!line.isEmpty()) continue; // 헤더 끝(빈 줄)까지 읽는다. 시험 요청은 본문이 없다
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        } catch (Exception ignored) {
        }
    }

    private void call(WebClient client, int port) {
        client.get().uri("http://127.0.0.1:" + port + "/ping").retrieve().toBodilessEntity().block(Duration.ofSeconds(5));
    }

    @Test
    void webClientDropsIdleConnectionBeforeUpstreamCloses() throws Exception {
        AtomicInteger accepted = keepAliveServer();
        int port = server.getLocalPort();
        config = new WebClientConfig(new AiProperties(null, null, null, null, null));
        WebClient client = config.defaultWebClient(3000);

        call(client, port);
        // 응답을 받은 뒤 연결이 풀로 돌아가는 일은 이벤트 루프에서 조금 늦게 끝난다. 바로 부르면 새 연결을 열 때가 있다
        Thread.sleep(300);
        call(client, port);
        assertThat(accepted.get()).as("바로 이어 부르면 연결을 다시 쓴다").isEqualTo(1);

        // 상대(Node·uvicorn)는 5초 쉬면 닫는다. 그보다 먼저(4초) 버리고 새 연결을 연다
        Thread.sleep(WebClientConfig.MAX_IDLE.toMillis() + 600);
        call(client, port);
        assertThat(accepted.get()).as("4초 넘게 쉰 연결은 버린다").isEqualTo(2);
    }

    @Test
    void redissonPoolIsSizedForSmallServer() {
        Config c = new Config();
        c.useSingleServer().setAddress("redis://127.0.0.1:6379");
        RedissonPoolConfig.apply(c);
        assertThat(c.getNettyThreads()).isEqualTo(RedissonPoolConfig.NETTY_THREADS);
        assertThat(c.getThreads()).isEqualTo(RedissonPoolConfig.THREADS);
        assertThat(c.useSingleServer().getConnectionMinimumIdleSize()).isEqualTo(RedissonPoolConfig.MIN_IDLE);
        assertThat(c.useSingleServer().getConnectionPoolSize()).isEqualTo(RedissonPoolConfig.POOL_SIZE);
        // 잠금 대기용 구독 연결은 기본값
        assertThat(c.useSingleServer().getSubscriptionConnectionPoolSize())
                .isEqualTo(new Config().useSingleServer().getSubscriptionConnectionPoolSize());
    }

    @Test
    void redissonClusterConfigIsNotSwitchedToSingle() {
        Config c = new Config();
        c.useClusterServers().addNodeAddress("redis://127.0.0.1:7000");
        RedissonPoolConfig.apply(c);
        assertThat(c.isClusterConfig()).isTrue();
        assertThat(c.isSingleConfig()).isFalse();
    }
}
