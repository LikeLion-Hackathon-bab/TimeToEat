package com.example.timetoeat.qa;

import com.example.timetoeat.infra.ai.HttpAiGateway;
import com.example.timetoeat.infra.ai.HttpRecommendGateway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;

import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * AI 호출이 제 WebClient(응답 제한)를 쓰는지. 필드에 둔 @Qualifier 는 Lombok 생성자로 옮겨지지 않아
 * @Primary 인 defaultWebClient(Socket 용 5초)가 들어갔다. 그러면 AI_FOOD_TIMEOUT_MILLIS 가 효과가 없다.
 */
class AiWebClientWiringIT extends QaIntegrationSupport {
    @Autowired HttpAiGateway food;
    @Autowired HttpRecommendGateway reco;
    @Autowired @Qualifier("foodAiWebClient") WebClient foodClient;
    @Autowired @Qualifier("aiWebClient") WebClient aiClient;

    @Test
    void gatewaysUseTheirOwnClients() {
        assertSame(foodClient, ReflectionTestUtils.getField(food, "aiWebClient"));
        assertSame(aiClient, ReflectionTestUtils.getField(reco, "aiWebClient"));
    }
}
