package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 푸시 토큰 지우기(DELETE /api/v1/push/tokens, 본문 token)를 HTTP 로 확인한다(빈틈 점검 A-API).
 * 등록(POST)은 NotificationIT 에 있지만 지우기는 시험한 곳이 없었다. Client 는 로그아웃 때 본문에 token 을 실어 보낸다.
 */
class PushTokenDeleteHttpIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwt;

    private ResultActions send(MockHttpServletRequestBuilder req, MemberEntity who, String body) throws Exception {
        if (who != null) req.header("Authorization", "Bearer " + jwt.issueToken(who, new Date()).getAccessToken());
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    private int rows(String token) {
        return jdbc.queryForObject("select count(*) from push_token where token=?", Integer.class, token);
    }

    @Test
    void 내_토큰만_지우고_남의_토큰은_그대로_둔다() throws Exception {
        MemberEntity a = member("김민준");
        MemberEntity b = member("최서연");
        String token = "fcm-" + UUID.randomUUID();
        String body = "{\"token\":\"" + token + "\",\"platform\":\"web\"}";
        send(post("/api/v1/push/tokens"), a, body).andExpect(status().isNoContent());
        assertEquals(1, rows(token));

        // 남이 같은 토큰 값으로 지워도 204(있는지 알려 주지 않는다)지만 행은 남는다
        send(delete("/api/v1/push/tokens"), b, "{\"token\":\"" + token + "\"}").andExpect(status().isNoContent());
        assertEquals(1, rows(token));

        send(delete("/api/v1/push/tokens"), a, "{\"token\":\"" + token + "\"}").andExpect(status().isNoContent());
        assertEquals(0, rows(token));
        // 다시 보내도 204
        send(delete("/api/v1/push/tokens"), a, "{\"token\":\"" + token + "\"}").andExpect(status().isNoContent());
    }

    @Test
    void 토큰이_없거나_본문이_틀리면_400_로그인_없으면_401() throws Exception {
        MemberEntity a = member("박지윤");
        send(delete("/api/v1/push/tokens"), a, "{}").andExpect(status().isBadRequest());
        send(delete("/api/v1/push/tokens"), a, "{\"token\":\"\"}").andExpect(status().isBadRequest());
        send(delete("/api/v1/push/tokens"), a, "{\"token\":\"" + "x".repeat(513) + "\"}").andExpect(status().isBadRequest());
        send(delete("/api/v1/push/tokens"), a, "not json").andExpect(status().isBadRequest());
        send(delete("/api/v1/push/tokens"), a, null).andExpect(status().isBadRequest());
        send(delete("/api/v1/push/tokens"), null, "{\"token\":\"t\"}").andExpect(status().isUnauthorized());
    }
}
