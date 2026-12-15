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
    private volatile String body = null;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath()
                    + (ex.getRequestURI().getQuery() == null ? "" : "?" + ex.getRequestURI().getQuery())
                    + " key=" + ex.getRequestHeaders().getFirst("X-Room-Key"));
            if (body == null) {
                ex.sendResponseHeaders(status, -1);
            } else {
                byte[] b = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(status, b.length);
                ex.getResponseBody().write(b);
            }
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

    @Test
    void 사진_한_장_지우기는_키를_쿼리로_보내고_결과를_나눈다() {
        var client = new WithdrawnPhotoClient(WebClient.create(), base(), "k");
        String key = "articles/7/2026-12-13/0f0e0d0c-0b0a-4909-8807-060504030201.jpg";
        assertEquals(WithdrawnPhotoClient.OneResult.DELETED, client.deleteUpload(7L, key));
        assertEquals("DELETE /api/members/7/uploads/one?key=articles/7/2026-12-13/0f0e0d0c-0b0a-4909-8807-060504030201.jpg key=k",
                requests.get(0));
        status = 400; // 그 회원의 사진이 아님: 다시 해도 같다
        assertEquals(WithdrawnPhotoClient.OneResult.REJECTED, client.deleteUpload(7L, key));
        status = 500;
        assertEquals(WithdrawnPhotoClient.OneResult.FAILED, client.deleteUpload(7L, key));
        status = 404; // 아직 한 장 지우기가 없는 예전 Socket: 다음에 다시
        assertEquals(WithdrawnPhotoClient.OneResult.FAILED, client.deleteUpload(7L, key));
    }

    @Test
    void 등록증_보기_주소는_키를_쿼리로_보내고_실패하면_비어_있다() {
        var client = new WithdrawnPhotoClient(WebClient.create(), base(), "k");
        String key = "owner-docs/7/2026-12-16/0f0e0d0c-0b0a-4909-8807-060504030201.jpg";
        status = 200;
        body = "{\"url\":\"https://s3.example.invalid/x?sig=1\",\"expiresIn\":300}";
        var got = client.ownerDocUrl(7L, key).orElseThrow();
        assertEquals("https://s3.example.invalid/x?sig=1", got.url());
        assertEquals(300, got.expiresIn());
        assertEquals("GET /api/members/7/uploads/owner-doc-url?key=" + key + " key=k", requests.get(0));
        body = null;
        status = 400;
        assertTrue(client.ownerDocUrl(7L, key).isEmpty());
        status = 500;
        assertTrue(client.ownerDocUrl(7L, key).isEmpty());
    }
}
