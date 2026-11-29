package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 글을 올릴 때 고른 식사 시간이 지금보다 늦어도 식사 상태의 마지막 식사 시각은 지금을 넘지 않는다.
 * 지금보다 이른 식사 시간은 고른 그대로 들어간다. 글의 끼니 시간은 어느 쪽이든 고른 값이다.
 */
@AutoConfigureMockMvc
@Import(MealStatusFutureMealTimeIT.FixedClock.class)
class MealStatusFutureMealTimeIT extends QaIntegrationSupport {
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 2026-11-20 18:11:00 KST */
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 20, 18, 11, 0);

    @TestConfiguration
    static class FixedClock {
        @Bean @Primary
        Clock fixedKstClock() {
            return Clock.fixed(NOW.atZone(KST).toInstant(), KST);
        }
    }

    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long create(long me, String mealTime) throws Exception {
        String location = mvc.perform(post("/api/v1/articles").with(as(me)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/" + UUID.randomUUID()
                                + ".png\",\"mealTime\":\"" + mealTime + "\",\"method\":\"ALBUM\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private LocalDateTime lastMealAt(long memberId) {
        return jdbc.queryForObject("select last_meal_at from member_meal_status where member_id=?", LocalDateTime.class, memberId);
    }

    @Test
    void laterMealTimeIsCappedAtNow() throws Exception {
        var me = member("야식");
        long id = create(me.getId(), "20:00:00");

        assertEquals(NOW, lastMealAt(me.getId()), "마지막 식사 시각은 올린 시각");
        assertEquals(LocalTime.of(20, 0), jdbc.queryForObject("select meal_time from article where id=?", LocalTime.class, id),
                "글의 끼니 시간은 고른 그대로");
    }

    @Test
    void earlierMealTimeIsKept() throws Exception {
        var me = member("점심");
        create(me.getId(), "12:00:00");

        assertEquals(NOW.with(LocalTime.NOON), lastMealAt(me.getId()), "지금보다 이른 식사 시간은 고른 시각 그대로");
    }
}
