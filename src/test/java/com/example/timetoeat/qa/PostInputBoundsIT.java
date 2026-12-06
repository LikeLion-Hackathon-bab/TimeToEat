package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공고 작성 입력 검증: 빠진 값·열 크기 초과는 500(DB 오류) 대신 400, 공고도 저장되지 않는다. "제한 없음" 인원은 그대로 된다. */
@AutoConfigureMockMvc
class PostInputBoundsIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** meetingAt은 한국 벽시계다. 테스트 JVM은 TZ=UTC로 돌 수 있다. */
    private static LocalDateTime seoulNow() {
        return LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul"));
    }

    private static String meetingAt() {
        return at(seoulNow().plusDays(1));
    }

    private static String at(LocalDateTime time) {
        return time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
    }

    private static String body(String meetingAt) {
        return "{\"targetCount\":2,\"meetingAt\":\"" + meetingAt + "\",\"location\":\"강남역\",\"message\":\"점심\"}";
    }

    private ResultActions create(long me, String json) throws Exception {
        return mvc.perform(post("/api/v1/posts").with(as(me)).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int postsOf(long me) {
        return jdbc.queryForObject("select count(*) from post where member_id=?", Integer.class, me);
    }

    @Test
    void invalidBodiesAre400AndStoreNothing() throws Exception {
        long me = member("공고작성").getId();
        String at = meetingAt();
        String[] bad = {
                "{\"targetCount\":2,\"location\":\"강남역\",\"message\":\"점심\"}",                                    // meetingAt 없음
                "{\"targetCount\":2,\"meetingAt\":\"" + at + "\",\"location\":\"" + "가".repeat(256) + "\",\"message\":\"점심\"}",
                "{\"targetCount\":2,\"meetingAt\":\"" + at + "\",\"location\":\" \",\"message\":\"점심\"}",
                "{\"targetCount\":2,\"meetingAt\":\"" + at + "\",\"location\":\"강남역\",\"message\":\"" + "가".repeat(101) + "\"}",
                "{\"targetCount\":0,\"meetingAt\":\"" + at + "\",\"location\":\"강남역\",\"message\":\"점심\"}",
        };
        for (String body : bad) {
            create(me, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUEST_001"));
        }
        assertEquals(0, postsOf(me));
    }

    @Test
    void boundaryAndUnlimitedTargetCountAreAccepted() throws Exception {
        long me = member("경계값").getId();
        create(me, "{\"targetCount\":2147483647,\"meetingAt\":\"" + meetingAt() + "\",\"location\":\"" + "가".repeat(255)
                + "\",\"message\":\"" + "가".repeat(100) + "\"}")
                .andExpect(status().isCreated());
        assertEquals(1, postsOf(me));
    }

    @Test
    void pastMeetingAtIs400AndStoresNothing() throws Exception {
        long me = member("지난시각").getId();
        for (LocalDateTime past : new LocalDateTime[]{seoulNow().minusDays(1), seoulNow().minusMinutes(1)}) {
            create(me, body(at(past))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("만날 시간이 이미 지났어요. 시간을 다시 골라 주세요."));
        }
        assertEquals(0, postsOf(me));
    }

    @Test
    void recruitmentEndsThirtyMinutesBeforeMeetingWhenItIsNear() throws Exception {
        long soon = member("곧만남").getId();
        create(soon, body(at(seoulNow().plusMinutes(60)))).andExpect(status().isCreated());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from post where member_id=? and timestampdiff(minute, expired_at, meeting_at) = 30",
                Integer.class, soon));

        long tooSoon = member("너무곧").getId();
        create(tooSoon, body(at(seoulNow().plusMinutes(30)))).andExpect(status().isBadRequest());

        long later = member("내일만남").getId();
        create(later, body(meetingAt())).andExpect(status().isCreated());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from post where member_id=? and timestampdiff(minute, created_at, expired_at) = 120",
                Integer.class, later));
    }
}
