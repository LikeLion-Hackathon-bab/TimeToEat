package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * RX-6: 방향별 키를 넣고 ROOM_RESULT_KEY 를 지운 뒤(옮기기 마지막 단계)의 모습.
 * Spring 은 SOCKET_TO_SPRING_KEY 만 받고, Socket 으로는 SPRING_TO_SOCKET_KEY 를 보낸다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "ROOM_RESULT_KEY=",
        "SOCKET_TO_SPRING_KEY=qa-socket-to-spring",
        "SPRING_TO_SOCKET_KEY=qa-spring-to-socket"
})
class InternalKeySplitIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired WithdrawnPhotoClient photos;

    private int result(String key) throws Exception {
        return mvc.perform(post("/api/v1/meetings/999999999/result").header("X-Room-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"a\"}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void springAcceptsOnlyTheSocketToSpringKey() throws Exception {
        assertNotEquals(403, result("qa-socket-to-spring"), "방향 키는 통과(없는 공고라 403 이 아닌 다른 답)");
        assertEquals(403, result(ROOM_KEY), "지운 예전 키는 거절");
        assertEquals(403, result("qa-spring-to-socket"), "반대 방향 키로는 결과를 저장할 수 없다");
    }

    @Test
    void springSendsTheSpringToSocketKey() {
        assertEquals("qa-spring-to-socket", ReflectionTestUtils.getField(photos, "roomKey"));
    }
}
