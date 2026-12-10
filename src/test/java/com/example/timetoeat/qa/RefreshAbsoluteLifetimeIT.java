package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.util.CookieUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** refresh 는 갱신할 때마다 늘어나지만, 그 기기에서 로그인한 지 30일이 지나면 더 이어지지 않는다. */
@AutoConfigureMockMvc
class RefreshAbsoluteLifetimeIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;

    private String loginAged(long memberId, int days) {
        String token = jwtService.issueForMember(memberId).getRefreshToken();
        jdbc.update("update refresh_token set created_at=? where token_hash = sha2(?, 256)", LocalDateTime.now().minusDays(days), token);
        return token;
    }

    @Test
    void sessionOlderThan30DaysIsRejectedAndRemoved() throws Exception {
        long id = member("오래된기기").getId();
        String token = loginAged(id, 31);
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, token)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REQUEST_011"));
        assertEquals(0, jdbc.queryForObject("select count(*) from refresh_token where member_id=?", Integer.class, id));
    }

    @Test
    void sessionWithin30DaysStillRotates() throws Exception {
        long id = member("최근기기").getId();
        String token = loginAged(id, 29);
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, token)))
                .andExpect(status().isOk());
    }
}
