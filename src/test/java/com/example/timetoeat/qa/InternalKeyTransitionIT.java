package com.example.timetoeat.qa;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** RX-6 옮기는 동안: 새 키를 넣었지만 ROOM_RESULT_KEY 가 남아 있으면 둘 다 받는다(Socket 을 아직 다시 띄우지 않은 몇 초). */
@AutoConfigureMockMvc
@TestPropertySource(properties = "SOCKET_TO_SPRING_KEY=qa-socket-to-spring")
class InternalKeyTransitionIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private int result(String key) throws Exception {
        return mvc.perform(post("/api/v1/meetings/999999999/result").header("X-Room-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"a\"}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void bothKeysWorkWhileLegacyIsStillSet() throws Exception {
        assertNotEquals(403, result("qa-socket-to-spring"));
        assertNotEquals(403, result(ROOM_KEY));
        assertEquals(403, result("wrong"));
    }
}
