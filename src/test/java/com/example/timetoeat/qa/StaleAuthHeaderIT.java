package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.util.CookieUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 만료된 Authorization 헤더가 붙어 와도 갱신·로그아웃은 refresh 쿠키로 처리한다(#213). */
@AutoConfigureMockMvc
class StaleAuthHeaderIT extends QaIntegrationSupport {
    private static final long TWO_DAYS_MS = 2L * 24 * 60 * 60 * 1000;

    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwtProvider;
    @Autowired JwtService jwtService;

    private String expiredHeader(MemberEntity m) {
        return "Bearer " + jwtProvider.generateAccessToken(m, new Date(System.currentTimeMillis() - TWO_DAYS_MS));
    }

    private Cookie refreshCookie(MemberEntity m) {
        return new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, jwtService.issueForMember(m.getId()).getRefreshToken());
    }

    @Test
    void 만료된_헤더로_보호된_API를_부르면_401() throws Exception {
        MemberEntity m = member("김민준");
        mvc.perform(get("/api/v1/articles/home").header("Authorization", expiredHeader(m)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 만료된_헤더와_맞는_쿠키로_갱신하면_200() throws Exception {
        MemberEntity m = member("최서연");
        mvc.perform(post("/api/v1/auth/refresh").header("Authorization", expiredHeader(m)).cookie(refreshCookie(m)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..accessToken").isNotEmpty());
    }

    @Test
    void 만료된_헤더와_맞는_쿠키로_로그아웃하면_200이고_refresh_행이_지워진다() throws Exception {
        MemberEntity m = member("박지윤");
        Cookie cookie = refreshCookie(m);
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", expiredHeader(m)).cookie(cookie))
                .andExpect(status().isOk());
        Integer rows = jdbc.queryForObject("select count(*) from refresh_token where member_id=?", Integer.class, m.getId());
        assertEquals(0, rows);
    }

    @Test
    void 만료된_헤더와_틀린_쿠키로_갱신하면_401() throws Exception {
        MemberEntity m = member("강태민");
        mvc.perform(post("/api/v1/auth/refresh").header("Authorization", expiredHeader(m))
                        .cookie(new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, "not-a-token")))
                .andExpect(status().isUnauthorized());
    }
}
