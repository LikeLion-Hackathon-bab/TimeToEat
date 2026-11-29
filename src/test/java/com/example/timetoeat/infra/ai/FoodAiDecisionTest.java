package com.example.timetoeat.infra.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** food-ai 응답에서 무엇을 식사 기록으로 쓰는지. decided 만 쓰고, 없으면 식별불가(저장 안 함). */
class FoodAiDecisionTest {

    private static HttpAiGateway.Det pick(String json) throws Exception {
        return HttpAiGateway.selectBestDetection(new ObjectMapper().readTree(json));
    }

    @Test
    void usesDecided() throws Exception {
        var d = pick("{\"decided\":{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.72},\"candidates\":[]}");
        assertEquals("01011001", d.code);
        assertEquals("쌀밥", d.label);
    }

    @Test
    void lowConfidenceCandidateIsNotUsed() throws Exception {
        // food-ai 가 확신하지 못해 decided 가 비었다. 예전에는 candidates[0](신뢰도 0.3)을 저장했다.
        var d = pick("{\"decided\":null,\"candidates\":[{\"code\":\"04017001\",\"label\":\"된장찌개\",\"confidence\":0.3}],"
                + "\"all_detections\":[{\"code\":\"00000000\",\"confidence\":0.6}]}");
        assertEquals("00000000", d.code);
    }

    @Test
    void backgroundOnlyIsUnknown() throws Exception {
        var d = pick("{\"decided\":null,\"candidates\":[],\"all_detections\":[{\"code\":\"00000000\",\"label\":\"식별불가\",\"confidence\":0.9}]}");
        assertEquals("00000000", d.code);
        assertEquals("00000000", pick("{}").code);
        assertEquals("00000000", HttpAiGateway.selectBestDetection(null).code);
    }

    private static java.util.List<com.example.timetoeat.domain.article.dto.ai.FoodCandidate> top(String json) throws Exception {
        return HttpAiGateway.topCandidates(new ObjectMapper().readTree(json));
    }

    @Test
    void candidatesSkipUnknownAndKeepTopThreeByConfidence() throws Exception {
        var c = top("{\"decided\":null,\"candidates\":["
                + "{\"code\":\"00000000\",\"label\":\"식별불가\",\"confidence\":0.9},"
                + "{\"code\":\"04017001\",\"label\":\"된장찌개\",\"confidence\":0.3},"
                + "{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.4},"
                + "{\"code\":\"02011027\",\"label\":\"자장면\",\"confidence\":0.1},"
                + "{\"code\":\"01014004\",\"label\":\"김밥\",\"confidence\":0.2},"
                + "{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.35}]}");
        assertEquals(java.util.List.of("01011001", "04017001", "01014004"),
                c.stream().map(x -> x.code()).toList());
        assertEquals("쌀밥", c.get(0).label());
        assertEquals(0.4, c.get(0).confidence(), 1e-9);
    }

    @Test
    void decidedIsAlwaysAmongCandidates() throws Exception {
        var c = top("{\"decided\":{\"code\":\"11015001\",\"label\":\"잡채\",\"confidence\":0.6},\"candidates\":["
                + "{\"code\":\"04017001\",\"label\":\"된장찌개\",\"confidence\":0.7},"
                + "{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.65},"
                + "{\"code\":\"01014004\",\"label\":\"김밥\",\"confidence\":0.62}]}");
        assertEquals(java.util.List.of("11015001", "04017001", "01011001"),
                c.stream().map(x -> x.code()).toList());
    }

    @Test
    void noCandidatesWhenOnlyBackgroundOrEmpty() throws Exception {
        assertTrue(top("{\"decided\":null,\"candidates\":[{\"code\":\"00000000\",\"confidence\":0.9}]}").isEmpty());
        assertTrue(top("{}").isEmpty());
        assertTrue(HttpAiGateway.topCandidates(null).isEmpty());
        // 라벨이 없으면 코드로 채운다
        assertEquals("01011001", top("{\"candidates\":[{\"code\":\"01011001\",\"confidence\":0.2}]}").get(0).label());
    }
}
