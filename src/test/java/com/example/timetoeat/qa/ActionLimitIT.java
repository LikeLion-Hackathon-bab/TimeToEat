package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 회원별 쓰기 횟수 제한(ActionLimiter). 실제 Redis 로 센다.
 * 기본 한도: 글쓰기·사진 바꾸기 10분 10개, 댓글 1분 20개, AI 다시 추천 1분 10번, 초대 코드 24시간 20개.
 * 넘으면 429 + Retry-After + {code, message}. 같은 Idempotency-Key 로 다시 보낸 요청은 세지 않는다.
 */
class ActionLimitIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MockHttpServletRequestBuilder article(long me, String key) {
        var req = post("/api/v1/articles").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"imageUrl\":\"https://cdn.example.invalid/l.jpg\",\"mealTime\":\"12:00:00\",\"method\":\"CAMERA\"}");
        return key == null ? req : req.header("Idempotency-Key", key);
    }

    private MockHttpServletRequestBuilder comment(long articleId, long me, String key) {
        var req = post("/api/v1/articles/" + articleId + "/comments").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"맛있겠다\"}");
        return key == null ? req : req.header("Idempotency-Key", key);
    }

    private static long idOf(MockHttpServletResponse res) {
        String location = res.getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private void assertTooMany(MockHttpServletRequestBuilder req, String code, long maxRetryAfter) throws Exception {
        var res = mvc.perform(req)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value(code))
                .andReturn().getResponse();
        long retryAfter = Long.parseLong(res.getHeader("Retry-After"));
        assertTrue(retryAfter >= 1 && retryAfter <= maxRetryAfter, "Retry-After=" + retryAfter);
        String message = com.jayway.jsonpath.JsonPath.read(res.getContentAsString(), "$.message");
        assertTrue(message.matches(".*[가-힣].*") && message.endsWith("주세요."), message);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void eleventhArticleIn10MinutesIs429ButResendingTheSameKeyStillReturnsTheFirstArticle() throws Exception {
        long me = member("글한도").getId();
        String firstKey = UUID.randomUUID().toString();
        long first = idOf(mvc.perform(article(me, firstKey)).andExpect(status().isCreated()).andReturn().getResponse());
        for (int i = 1; i < 10; i++) mvc.perform(article(me, null)).andExpect(status().isCreated());

        assertTooMany(article(me, null), "ARTICLE_TOO_MANY", 600);
        assertTooMany(article(me, UUID.randomUUID().toString()), "ARTICLE_TOO_MANY", 600);
        assertEquals(10, count("select count(*) from article where author_id=?", me));

        // 응답을 못 받은 앱의 재전송(같은 키)은 한도를 넘었어도 처음 글을 돌려준다
        long again = idOf(mvc.perform(article(me, firstKey)).andExpect(status().isCreated()).andReturn().getResponse());
        assertEquals(first, again);

        // 다른 회원은 따로 센다
        long other = member("글한도남").getId();
        mvc.perform(article(other, null)).andExpect(status().isCreated());
    }

    @Test
    void changingThePhotoCountsAsAWriteButEditingOtherThingsDoesNot() throws Exception {
        long me = member("사진한도").getId();
        long id = idOf(mvc.perform(article(me, null)).andExpect(status().isCreated()).andReturn().getResponse());
        for (int i = 1; i < 10; i++) mvc.perform(article(me, null)).andExpect(status().isCreated());

        long version = count("select version from article where id=?", id);
        var photo = put("/api/v1/articles/" + id).with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version + ",\"imageUrl\":\"https://cdn.example.invalid/new.jpg\",\"method\":\"ALBUM\","
                        + "\"mealTime\":\"12:00:00\",\"taggedMemberIds\":[]}");
        assertTooMany(photo, "ARTICLE_TOO_MANY", 600);

        // 사진을 그대로 두고 끼니만 바꾸는 고치기는 세지 않는다
        mvc.perform(put("/api/v1/articles/" + id).with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":" + version + ",\"imageUrl\":\"https://cdn.example.invalid/l.jpg\","
                                + "\"mealTime\":\"11:00:00\",\"taggedMemberIds\":[]}"))
                .andExpect(status().isOk());
    }

    @Test
    void twentyFirstCommentInAMinuteIs429AndResendIsNotCounted() throws Exception {
        MemberEntity author = member("댓글한도글쓴이");
        MemberEntity friend = member("댓글한도");
        befriend(author, friend);
        long a = idOf(mvc.perform(article(author.getId(), null)).andExpect(status().isCreated()).andReturn().getResponse());

        String key = UUID.randomUUID().toString();
        String first = mvc.perform(comment(a, friend.getId(), key)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        // 같은 키 재전송은 세지 않는다: 19번 더 쓸 수 있어야 한다
        for (int i = 0; i < 5; i++) {
            assertEquals(first, mvc.perform(comment(a, friend.getId(), key)).andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString());
        }
        for (int i = 1; i < 20; i++) mvc.perform(comment(a, friend.getId(), null)).andExpect(status().isCreated());

        assertTooMany(comment(a, friend.getId(), null), "COMMENT_TOO_MANY", 60);
        assertEquals(20, count("select count(*) from article_comment where article_id=?", a));
        assertEquals(20, count("select comment_count from article where id=?", a));
        // 한도를 넘은 뒤에도 재전송은 처음 댓글
        assertEquals(first, mvc.perform(comment(a, friend.getId(), key)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void eleventhRefreshInAMinuteIs429ButPlainRequestsAreNotCounted() throws Exception {
        long me = member("추천한도").getId();
        // AI 서버가 없는 시험 환경이라 응답은 503 이나 대체 추천일 수 있다. 429 만 아니면 된다
        for (int i = 0; i < 15; i++) {
            int s = mvc.perform(get("/api/v1/recommendations/me").with(as(me))).andReturn().getResponse().getStatus();
            assertNotEquals(429, s, "refresh 없는 요청은 세지 않는다");
        }
        for (int i = 0; i < 10; i++) {
            int s = mvc.perform(get("/api/v1/recommendations/me?refresh=true").with(as(me))).andReturn().getResponse().getStatus();
            assertNotEquals(429, s, (i + 1) + "번째 다시 추천");
        }
        assertTooMany(get("/api/v1/recommendations/me?refresh=true").with(as(me)), "RECOMMENDATION_REFRESH_TOO_MANY", 60);
    }

    @Test
    void twentyFirstReferralCodeInADayIs429() throws Exception {
        long me = member("초대한도").getId();
        for (int i = 0; i < 20; i++) mvc.perform(post("/api/v1/referrals").with(as(me))).andExpect(status().isOk());
        assertTooMany(post("/api/v1/referrals").with(as(me)), "REFERRAL_CODE_TOO_MANY", 24 * 3600);
        assertEquals(20, count("select count(*) from referral_code where inviter_id=?", me));
    }
}
