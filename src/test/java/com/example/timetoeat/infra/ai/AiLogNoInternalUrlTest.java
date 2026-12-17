package com.example.timetoeat.infra.ai;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.example.timetoeat.domain.article.entity.MealAnalysisStatus;
import com.example.timetoeat.domain.article.service.MealSuggestionService;
import com.example.timetoeat.infra.ai.retry.AiInferRequestMessage;
import com.example.timetoeat.infra.ai.retry.AiRetryConsumer;
import com.example.timetoeat.infra.ai.retry.AiRetryFailedException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;

import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** AI 호출 실패 로그(WARN 이상)에 AI 서버 내부 주소(http://food-ai:8000/..., 호스트:포트)가 남지 않는다. */
class AiLogNoInternalUrlTest {

    private static final LocalDateTime MEAL = LocalDateTime.of(2026, 12, 10, 12, 0);
    private static final String IMAGE = "https://cdn.example.com/a.jpg";

    private final List<Runnable> cleanup = new ArrayList<>();

    @AfterEach
    void detach() {
        cleanup.forEach(Runnable::run);
    }

    /** 로거에 붙여 WARN 이상 줄을 메시지 + 스택 글자로 모은다. */
    private List<String> capture(Class<?> type) {
        return capture(type.getName());
    }

    private List<String> capture(String name) {
        Logger logger = (Logger) LoggerFactory.getLogger(name);
        ListAppender<ILoggingEvent> app = new ListAppender<>();
        app.start();
        logger.addAppender(app);
        cleanup.add(() -> logger.detachAppender(app));
        return new ListView(app);
    }

    private static final class ListView extends java.util.AbstractList<String> {
        private final ListAppender<ILoggingEvent> app;
        ListView(ListAppender<ILoggingEvent> app) { this.app = app; }
        private List<String> lines() {
            return app.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                    .map(e -> e.getFormattedMessage()
                            + (e.getThrowableProxy() == null ? "" : "\n" + ThrowableProxyUtil.asString(e.getThrowableProxy())))
                    .toList();
        }
        @Override public String get(int i) { return lines().get(i); }
        @Override public int size() { return lines().size(); }
    }

    private static void assertNoUrl(List<String> lines) {
        assertFalse(lines.isEmpty(), "WARN 줄이 있어야 한다");
        for (String l : lines) {
            assertFalse(l.contains("http://"), l);
            assertFalse(l.contains("food-ai:8000") || l.contains("127.0.0.1"), l);
        }
    }

    /** WebClient 가 연결 실패 때 던지는 예외. 메시지에 요청 주소가 들어 있다. */
    private static WebClientRequestException connectFailure() {
        return new WebClientRequestException(new ConnectException("Connection refused"), HttpMethod.POST,
                URI.create("http://food-ai:8000/v1/infer"), new HttpHeaders());
    }

    private static int closedPort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static Path image() throws Exception {
        Path p = Files.createTempFile("food", ".jpg");
        var img = new java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_RGB);
        javax.imageio.ImageIO.write(img, "jpg", p.toFile());
        return p;
    }

    private static HttpAiGateway gateway(String baseUrl) {
        return new HttpAiGateway(WebClient.builder().build(), new AiProperties(baseUrl, null, null, "qa-key", 5_000));
    }

    @Test
    void reasonIsShortAndHasNoAddress() throws Exception {
        RuntimeException real = assertThrows(RuntimeException.class,
                () -> gateway("http://127.0.0.1:" + closedPort()).inferFoodSync(1L, 7L, image().toString(), MEAL));
        assertTrue(real.toString().contains("127.0.0.1"), "WebClient 예외 메시지에는 주소가 있다: " + real);
        assertEquals("connect failed", AiFailureReason.of(real));
        assertEquals("connect failed", AiFailureReason.of(connectFailure()));
        assertEquals("http 503", AiFailureReason.of(new AiHttpFailureException(503)));
        assertEquals("timeout", AiFailureReason.of(new RuntimeException(new java.util.concurrent.TimeoutException("x"))));
        assertEquals("error", AiFailureReason.of(new IllegalStateException("http://food-ai:8000 down")));
    }

    @Test
    void runnerRetryAndGiveUpLinesHaveNoAddress() throws Exception {
        var lines = capture(FoodInferenceRunner.class);
        AiGateway ai = mock(AiGateway.class);
        MealSuggestionService suggestions = mock(MealSuggestionService.class);
        ArticleImageFetcher fetcher = mock(ArticleImageFetcher.class);
        when(fetcher.fetch(anyString())).thenAnswer(i -> Files.createTempFile("food-", ".jpg"));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenThrow(connectFailure());
        var runner = new FoodInferenceRunner(ai, suggestions, fetcher, Optional.empty(), 1, List.of(10L));

        runner.submit(1L, 7L, IMAGE, MEAL);
        verify(suggestions, timeout(5_000)).markAnalysis(1L, IMAGE, MealAnalysisStatus.FAILED);

        assertNoUrl(lines);
        assertTrue(lines.stream().anyMatch(l -> l.contains("retry in") && l.contains("reason=connect failed")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.contains("give up") && l.contains("reason=connect failed")), lines.toString());
    }

    @Test
    void gatewayErrorAnswerLineHasNoAddress() throws Exception {
        // 실패 줄은 ai_call 로그가 남긴다
        var lines = capture(AiCallLog.LOG.getName());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/infer", ex -> {
            ex.getRequestBody().readAllBytes();
            byte[] res = "{\"detail\":\"busy\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(503, res.length);
            ex.getResponseBody().write(res);
            ex.close();
        });
        server.start();
        try {
            var e = assertThrows(AiHttpFailureException.class, () -> gateway("http://127.0.0.1:" + server.getAddress().getPort())
                    .inferFoodSync(1L, 7L, image().toString(), MEAL));
            assertEquals("http 503", e.getMessage());
        } finally {
            server.stop(0);
        }
        assertNoUrl(lines);
    }

    @Test
    void retryQueueFailureDropsAddressFromRethrownException() throws Exception {
        var lines = capture(AiRetryConsumer.class);
        FoodInferenceRunner runner = mock(FoodInferenceRunner.class);
        doThrow(connectFailure()).when(runner).inferAndSave(anyLong(), anyLong(), anyString(), any());

        var e = assertThrows(AiRetryFailedException.class,
                () -> new AiRetryConsumer(runner).consume(new AiInferRequestMessage(1L, 7L, IMAGE, MEAL)));

        assertNull(e.getCause(), "원래 예외(주소 포함)를 달지 않는다");
        assertFalse(e.toString().contains("http://"), e.toString());
        assertNoUrl(lines);
    }
}
