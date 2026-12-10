package com.example.timetoeat.qa;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 쓰지 않던 Spring Security 기본 로그아웃 경로(/api/auth/logout)를 껐다.
 * CSRF 를 꺼 둬서 이 경로는 GET 으로도 세션을 끊었다. 이제는 다른 보호된 경로처럼 401 JSON 이다.
 * 진짜 로그아웃(POST /api/v1/auth/logout)은 그대로다.
 */
@AutoConfigureMockMvc
class LegacyLogoutPathIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    @Test
    void legacyLogoutPathNoLongerEndsTheSession() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/api/auth/logout").session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").exists());
        assertFalse(session.isInvalid(), "다른 사이트의 GET 한 번으로 세션이 끊기면 안 된다");
        mvc.perform(post("/api/auth/logout")).andExpect(status().isUnauthorized());
    }

    @Test
    void realLogoutStillWorks() throws Exception {
        mvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("refreshToken", "not-a-jwt")))
                .andExpect(status().isOk());
    }
}
