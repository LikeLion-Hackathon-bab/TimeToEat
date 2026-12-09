package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.service.KakaoUnlinkClient.Result;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 탈퇴 때 카카오 연결 끊기(KakaoUnlinkClient). 실제 카카오 대신 이 시험이 띄운 로컬 HTTP 서버에 보낸다.
 * 결과마다 탈퇴 정리가 다르게 움직인다: 끊김·이미 끊김은 끝, 키 오류·실패는 다음 주기에 다시 한다.
 */
class KakaoUnlinkClientTest {

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String body = "{\"id\":123}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String form = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath()
                    + " auth=" + ex.getRequestHeaders().getFirst("Authorization")
                    + " type=" + ex.getRequestHeaders().getFirst("Content-Type")
                    + " form=" + form);
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private KakaoUnlinkClient client(String adminKey) {
        return new KakaoUnlinkClient(adminKey, "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Test
    void 어드민_키로_사용자_번호를_보내_연결을_끊는다() {
        assertEquals(Result.UNLINKED, client(" admin-key ").unlink("123"));

        assertEquals(1, requests.size());
        String req = requests.get(0);
        assertTrue(req.startsWith("POST /v1/user/unlink "), req);
        assertTrue(req.contains("auth=KakaoAK admin-key "), "앞뒤 공백을 뺀 어드민 키: " + req);
        assertTrue(req.contains("type=application/x-www-form-urlencoded"), req);
        assertTrue(req.contains("target_id_type=user_id"), req);
        assertTrue(req.contains("target_id=123"), req);
    }

    @Test
    void 어드민_키가_없거나_카카오_번호가_없으면_부르지_않는다() {
        assertFalse(client("  ").configured());
        assertEquals(Result.SKIPPED, client("").unlink("123"));
        assertEquals(Result.SKIPPED, client(null).unlink("123"));
        assertEquals(Result.SKIPPED, client("admin-key").unlink(null));
        assertEquals(Result.SKIPPED, client("admin-key").unlink(" "));
        assertTrue(requests.isEmpty());
    }

    @Test
    void 이미_끊긴_사용자_400_코드_101은_끝난_것으로_본다() {
        status = 400;
        body = "{\"msg\":\"NotRegisteredUserException\",\"code\":-101}";
        assertEquals(Result.ALREADY_GONE, client("admin-key").unlink("123"));
    }

    @Test
    void 다른_400은_실패로_두어_다시_한다() {
        status = 400;
        body = "{\"msg\":\"invalid parameter\",\"code\":-2}";
        assertEquals(Result.FAILED, client("admin-key").unlink("123"));
        body = "{\"msg\":\"x\",\"code\":-1010}"; // -101 로 시작하지만 다른 코드
        assertEquals(Result.FAILED, client("admin-key").unlink("123"));
    }

    @Test
    void 어드민_키가_틀리면_키_오류로_알린다() {
        status = 401;
        body = "{\"msg\":\"wrong appKey\",\"code\":-401}";
        assertEquals(Result.BAD_KEY, client("wrong-key").unlink("123"));
    }

    @Test
    void 카카오_서버_오류나_연결_실패도_실패로_둔다() throws IOException {
        status = 500;
        body = "{}";
        assertEquals(Result.FAILED, client("admin-key").unlink("123"));

        int closedPort;
        try (var s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        assertEquals(Result.FAILED, new KakaoUnlinkClient("admin-key", "http://127.0.0.1:" + closedPort).unlink("123"));
    }
}
