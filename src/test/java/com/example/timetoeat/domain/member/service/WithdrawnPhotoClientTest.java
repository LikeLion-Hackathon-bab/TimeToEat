package com.example.timetoeat.domain.member.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 탈퇴 회원 사진 원본 삭제 요청(WithdrawnPhotoClient). 실제 Socket 서버 대신 로컬 HTTP 서버에 보낸다.
 * false 를 돌려주면 탈퇴 정리가 다음 주기에 다시 부른다.
 */
class WithdrawnPhotoClientTest {

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 204;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath()
                    + " key=" + ex.getRequestHeaders().getFirst("X-Room-Key"));
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void 회원_번호로_삭제를_요청하고_방_키를_붙인다() {
        // 주소 끝의 / 는 떼고 붙인다
        var client = new WithdrawnPhotoClient(WebClient.create(), base() + "//", "qa-room-key");
        assertTrue(client.deleteUploads(7L));
        assertEquals(List.of("DELETE /api/members/7/uploads key=qa-room-key"), requests);
    }

    @Test
    void 서버가_실패하면_false_로_다음_주기에_다시_한다() {
        status = 500;
        assertFalse(new WithdrawnPhotoClient(WebClient.create(), base(), "k").deleteUploads(7L));
        status = 401; // 방 키가 틀림
        assertFalse(new WithdrawnPhotoClient(WebClient.create(), base(), "wrong").deleteUploads(7L));
    }

    @Test
    void 연결이_안_되면_false() throws IOException {
        int closedPort;
        try (var s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        assertFalse(new WithdrawnPhotoClient(WebClient.create(), "http://127.0.0.1:" + closedPort, "k").deleteUploads(7L));
    }
}
