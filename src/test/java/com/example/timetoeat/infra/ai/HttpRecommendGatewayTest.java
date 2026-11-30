package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 개인 추천(#297). 추천 서버는 식사 기록을 갖고 있지 않아 exclude_menus 로 받은 코드만 뺀다.
 * 음식이 아닌 분류(식별불가·blank·test·숟가락)도 돌려준다.
 */
class HttpRecommendGatewayTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String rec(String code, String label) {
        return "{\"code\":\"" + code + "\",\"label\":\"" + label + "\",\"group_score\":0.6,\"member_scores\":{},\"reasons\":[\"중간 취향\"]}";
    }

    private static JsonNode answer(String recs, String perUserExcluded) throws Exception {
        return JSON.readTree("{\"user_ids\":[\"1\"],\"exclude_days\":3,\"per_user\":[{\"user_id\":\"1\",\"excluded_codes\":" + perUserExcluded
                + "}],\"group_excluded\":{\"mode\":\"union\",\"codes\":[]},\"recommendations\":[" + recs + "]}");
    }

    @Test
    void sendsRecentMealsAsExcludeMenusAndAsksForSpare() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/recommend", ex -> {
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] res = ("{\"per_user\":[],\"recommendations\":[" + rec("03021005", "불고기") + "]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, res.length);
            ex.getResponseBody().write(res);
            ex.close();
        });
        server.start();
        try {
            var gw = new HttpRecommendGateway(WebClient.builder().build(),
                    new AiProperties(null, "http://127.0.0.1:" + server.getAddress().getPort(), null, "qa-key", 3000));
            var r = gw.recommendForMember(1L, 3, 5, List.of("06011001", "01011001"));

            JsonNode sent = JSON.readTree(body.get());
            assertEquals("[\"1\"]", sent.get("user_ids").toString());
            assertEquals(3, sent.get("exclude_days").asInt());
            assertEquals("[{\"code\":\"06011001\"},{\"code\":\"01011001\"}]", sent.get("exclude_menus").toString());
            assertTrue(sent.get("top_k").asInt() > 5, "음식 아닌 분류를 걸러도 5개가 남게 넉넉히 받는다");
            assertEquals(List.of("06011001", "01011001"), r.excludedCodes());
            assertEquals("불고기", r.items().get(0).label());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void dropsNotFoodLabelsAndStillFillsTopK() throws Exception {
        JsonNode root = answer(String.join(",",
                rec("00000000", "식별불가"), rec("00000002", "blank2"), rec("15011019", "test3"), rec("spoon", "숟가락"),
                rec("01012006", "01012006"),
                rec("03011010", "팥죽"), rec("04012009", "쑥된장국"), rec("08011008", "해물볶음")), "[]");

        MenuRecommendationResponse r = HttpRecommendGateway.parse(root, 3, List.of());

        assertEquals(List.of("팥죽", "쑥된장국", "해물볶음"), r.items().stream().map(MenuRecommendationResponse.Item::label).toList());
    }

    @Test
    void dropsRecentMealEvenIfServerReturnsIt() throws Exception {
        JsonNode root = answer(String.join(",", rec("06011001", "초밥"), rec("03011010", "팥죽")), "[\"02011027\"]");

        MenuRecommendationResponse r = HttpRecommendGateway.parse(root, 5, List.of("06011001"));

        assertEquals(List.of("팥죽"), r.items().stream().map(MenuRecommendationResponse.Item::label).toList());
        assertEquals(List.of("06011001", "02011027"), r.excludedCodes(), "보낸 코드와 서버가 뺀 코드를 겹치지 않게 합친다");
    }

    @Test
    void foodNamesThatOnlyLookSimilarAreKept() throws Exception {
        JsonNode root = answer(String.join(",", rec("01011001", "쌀밥"), rec("09011001", "testy버거")), "[]");

        assertEquals(2, HttpRecommendGateway.parse(root, 5, List.of()).items().size());
    }
}
