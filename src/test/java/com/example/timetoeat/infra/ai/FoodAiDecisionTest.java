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
}
