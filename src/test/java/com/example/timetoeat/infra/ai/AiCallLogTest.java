package com.example.timetoeat.infra.ai;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import io.netty.channel.ChannelOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** ai_call 한 줄 로그: 형식·상태 구분·attempt, 그리고 주소·회원 id·키가 들어가지 않는지. */
class AiCallLogTest {

    private static final String MV = "siglip-base-patch16-256-multilingual@8952a4e+labels.1a2b3c4d+rules.2";
    private static final String LINE = "ai_call service=\\S+ op=\\S+ status=(ok|http_4xx|http_5xx|timeout|error) http=(\\d{3}|-) ms=\\d+"
            + " model_version=\\S+ article=\\S+ decided=\\S+ cands=\\S+ items=\\S+ attempt=\\d+";

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger("ai_call");
    private final List<HttpServer> servers = new java.util.ArrayList<>();

    @BeforeEach
    void capture() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void release() {
        logger.detachAppender(appender);
        servers.forEach(s -> s.stop(0));
    }

    private String onlyLine() {
        assertEquals(1, appender.list.size(), "호출 한 번에 한 줄");
        String line = appender.list.get(0).getFormattedMessage();
        assertTrue(line.matches(LINE), line);
        assertFalse(line.contains("127.0.0.1") || line.contains("http://") || line.contains("qa-key")
                || line.contains("user") || line.contains(".jpg"), "주소·키·회원·사진 정보 없음: " + line);
        return line;
    }

    private String serve(String path, int status, String body, long delayMillis) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.createContext(path, ex -> {
            ex.getRequestBody().readAllBytes();
            try { Thread.sleep(delayMillis); } catch (InterruptedException ignored) { }
            byte[] res = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, res.length);
            ex.getResponseBody().write(res);
            ex.close();
        });
        server.start();
        servers.add(server);
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static HttpAiGateway food(String base, WebClient client) {
        return new HttpAiGateway(client, new AiProperties(base, null, null, "qa-key", 10_000));
    }

    private static String image() throws Exception {
        Path p = Files.createTempFile("food", ".jpg");
        Files.write(p, new byte[]{1, 2, 3});
        return p.toString();
    }

    private static final LocalDateTime MEAL = LocalDateTime.of(2026, 12, 10, 12, 0);

    @Test
    void foodSuccessLineHasVersionDecidedCountsAndAttempt() throws Exception {
        String base = serve("/v1/infer", 200, "{\"user_id\":\"7\",\"model_version\":\"" + MV + "\","
                + "\"decided\":{\"code\":\"04017001\",\"label\":\"된장찌개\",\"confidence\":0.8},"
                + "\"candidates\":[{\"code\":\"04017001\",\"label\":\"된장찌개\",\"confidence\":0.8},{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.1}],"
                + "\"items\":[{\"code\":\"04017001\"},{\"code\":\"01011001\"}],\"all_detections\":[]}", 0);

        var r = AiCallLog.withAttempt(2, () -> food(base, WebClient.builder().build()).inferFoodSync(12L, 7L, image(), MEAL));

        assertEquals(MV, r.getModelVersion());
        String line = onlyLine();
        assertTrue(line.startsWith("ai_call service=food op=infer status=ok http=200 ms="), line);
        assertTrue(line.endsWith(" model_version=" + MV + " article=12 decided=04017001 cands=2 items=2 attempt=2"), line);
    }

    @Test
    void oldFoodAiWithoutVersionOrDecided() throws Exception {
        String base = serve("/v1/infer", 200, "{\"decided\":null,\"candidates\":[]}", 0);
        var r = food(base, WebClient.builder().build()).inferFoodSync(12L, 7L, image(), MEAL);
        assertNull(r.getModelVersion());
        assertTrue(onlyLine().endsWith(" model_version=- article=12 decided=- cands=0 items=0 attempt=1"));
    }

    @Test
    void httpErrorsAreSplitIntoClientAndServer() throws Exception {
        String bad = serve("/v1/infer", 422, "{\"detail\":\"user 7 missing http://secret\"}", 0);
        assertThrows(AiRequestRejectedException.class, () -> food(bad, WebClient.builder().build()).inferFoodSync(12L, 7L, image(), MEAL));
        assertTrue(onlyLine().startsWith("ai_call service=food op=infer status=http_4xx http=422 "));
        assertEquals(ch.qos.logback.classic.Level.WARN, appender.list.get(0).getLevel());

        appender.list.clear();
        String down = serve("/v1/infer", 503, "{}", 0);
        assertThrows(RuntimeException.class, () -> AiCallLog.withAttempt(3,
                () -> food(down, WebClient.builder().build()).inferFoodSync(12L, 7L, image(), MEAL)));
        String line = onlyLine();
        assertTrue(line.startsWith("ai_call service=food op=infer status=http_5xx http=503 "), line);
        assertTrue(line.endsWith(" decided=- cands=- items=- attempt=3"), line);
    }

    @Test
    void slowAnswerIsTimeoutAndRefusedConnectionIsError() throws Exception {
        String slow = serve("/v1/infer", 200, "{}", 1500);
        WebClient shortClient = WebClient.builder().clientConnector(new ReactorClientHttpConnector(
                HttpClient.create().option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 500).responseTimeout(Duration.ofMillis(200)))).build();
        assertThrows(RuntimeException.class, () -> food(slow, shortClient).inferFoodSync(12L, 7L, image(), MEAL));
        assertTrue(onlyLine().startsWith("ai_call service=food op=infer status=timeout http=- "));

        appender.list.clear();
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) { closedPort = s.getLocalPort(); }
        assertThrows(RuntimeException.class, () -> food("http://127.0.0.1:" + closedPort, WebClient.builder().build())
                .inferFoodSync(12L, 7L, image(), MEAL));
        assertTrue(onlyLine().startsWith("ai_call service=food op=infer status=error http=- "));
    }

    @Test
    void recommendLinesForSuccessAndFailure() throws Exception {
        String ok = serve("/v1/recommend", 200, "{\"per_user\":[],\"recommendations\":["
                + "{\"code\":\"03021005\",\"label\":\"불고기\"},{\"code\":\"00000000\",\"label\":\"식별불가\"}]}", 0);
        new HttpRecommendGateway(WebClient.builder().build(), new AiProperties(null, ok, null, "qa-key", 3000))
                .recommendForMember(99L, 3, 5, List.of());
        assertTrue(onlyLine().endsWith(" model_version=- article=- decided=- cands=2 items=- attempt=1"));
        assertTrue(appender.list.get(0).getFormattedMessage().startsWith("ai_call service=reco op=recommend status=ok http=200 "));

        appender.list.clear();
        String down = serve("/v1/recommend", 503, "{}", 0);
        assertThrows(RuntimeException.class, () -> new HttpRecommendGateway(WebClient.builder().build(),
                new AiProperties(null, down, null, "qa-key", 3000)).recommendForMember(99L, 3, 5, List.of()));
        assertTrue(onlyLine().startsWith("ai_call service=reco op=recommend status=http_5xx http=503 "));
    }

    @Test
    void disabledAiMakesNoCallAndNoLine() {
        var gw = new HttpAiGateway(WebClient.builder().build(), new AiProperties("http://127.0.0.1:1", null, null, "", 1000));
        assertThrows(AiProperties.AiDisabledException.class, () -> gw.inferFoodSync(12L, 7L, "/nope.jpg", MEAL));
        assertTrue(appender.list.isEmpty());
    }

    @Test
    void modelVersionParsing() throws Exception {
        ObjectMapper json = new ObjectMapper();
        assertEquals(MV, HttpAiGateway.modelVersion(json.readTree("{\"model_version\":\"" + MV + "\"}")));
        assertNull(HttpAiGateway.modelVersion(json.readTree("{}")), "필드 없음");
        assertNull(HttpAiGateway.modelVersion(json.readTree("{\"model_version\":null}")));
        assertNull(HttpAiGateway.modelVersion(json.readTree("{\"model_version\":\"  \"}")));
        assertNull(HttpAiGateway.modelVersion(json.readTree("{\"model_version\":3}")));
        assertNull(HttpAiGateway.modelVersion(json.readTree("{\"model_version\":\"" + "a".repeat(121) + "\"}")), "열 길이 120 초과");
        assertNull(HttpAiGateway.modelVersion(null));
    }

    @Test
    void oddVersionTextDoesNotBreakTheLine() {
        String line = AiCallLog.line("food", "infer", "ok", "200", 5, "bad value\nnext=1", 1L, "04017001", 1, 0, 1);
        assertTrue(line.contains(" model_version=- "), line);
        assertFalse(line.contains("\n"));
    }

    @Test
    void attemptIsRestoredAfterWork() throws Exception {
        assertEquals(1, AiCallLog.currentAttempt());
        AiCallLog.withAttempt(4, () -> AiCallLog.withAttempt(5, () -> null));
        assertEquals(1, AiCallLog.currentAttempt());
    }
}
