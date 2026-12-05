package com.example.timetoeat.domain.post.domain.event;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** #501: 닫은 신청 수는 큐를 거쳐도 남고, 이 필드 전에 들어간 메시지는 0건으로 읽힌다. */
class PostExpiredEventJsonTest {
    // 스프링 부트 기본과 같이 모르는 필드는 넘긴다
    private final JsonMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    @Test
    void 닫은_신청_수가_큐를_거쳐도_남는다() {
        String json = mapper.writeValueAsString(new PostExpiredEvent(null, 3));
        assertThat(mapper.readValue(json, PostExpiredEvent.class).closedRequestCount()).isEqualTo(3);
    }

    @Test
    void 예전_메시지는_0건으로_읽는다() {
        assertThat(mapper.readValue("{\"post\":null}", PostExpiredEvent.class).closedRequestCount()).isZero();
    }
}
