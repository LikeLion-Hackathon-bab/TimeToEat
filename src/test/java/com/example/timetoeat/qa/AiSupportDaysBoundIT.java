package com.example.timetoeat.qa;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** AI 지원 API의 days 는 1~365. 큰 값으로 전체 식사 기록을 훑는 조회를 막는다. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.ai.api-key=qa-ai-key")
class AiSupportDaysBoundIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    @Test
    void daysOutsideOneTo365Is400() throws Exception {
        long id = member("AI대상").getId();
        String url = "/api/v1/ai/support/users/" + id + "/excluded-codes";
        mvc.perform(get(url).param("days", "365").header("X-AI-KEY", "qa-ai-key")).andExpect(status().isOk());
        mvc.perform(get(url).param("days", "366").header("X-AI-KEY", "qa-ai-key")).andExpect(status().isBadRequest());
        mvc.perform(get(url).param("days", "0").header("X-AI-KEY", "qa-ai-key")).andExpect(status().isBadRequest());
    }
}
