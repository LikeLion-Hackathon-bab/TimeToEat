package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 업로드 주소는 articles/{회원번호}/... 모양이다. 다른 회원 번호가 든 주소로는 글을 만들지 못한다.
 * 그 모양이 아닌 허용 호스트 주소는 그대로 받는다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.ai.image-allowed-hosts=cdn.example.invalid")
class ArticleImageOwnerIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static String article(String url) {
        return "{\"imageUrl\":\"" + url + "\",\"mealTime\":\"12:00:00\",\"method\":\"ALBUM\"}";
    }

    private int articlesOf(long me) {
        return jdbc.queryForObject("select count(*) from article where author_id=?", Integer.class, me);
    }

    @Test
    void anotherMembersUploadPathIsRejected() throws Exception {
        long a = member("올린사람").getId();
        long b = member("다른사람").getId();
        String cdn = "https://cdn.example.invalid";

        for (String others : new String[]{
                cdn + "/articles/" + a + "/2026-11-29/photo.jpg",
                // 점 경로로 돌아가도 실제로 가리키는 경로로 본다
                cdn + "/articles/" + b + "/../" + a + "/2026-11-29/photo.jpg"}) {
            mvc.perform(post("/api/v1/articles").with(as(b)).contentType(MediaType.APPLICATION_JSON).content(article(others)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("NOT_OWNED_IMAGE"));
        }
        assertEquals(0, articlesOf(b));

        mvc.perform(post("/api/v1/articles").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                        .content(article(cdn + "/articles/" + a + "/2026-11-29/photo.jpg")))
                .andExpect(status().isCreated());
        assertEquals(1, articlesOf(a));
    }

    @Test
    void otherPathsOnAllowedHostAreStillAccepted() throws Exception {
        long me = member("예전주소").getId();
        for (String ok : new String[]{
                "https://cdn.example.invalid/articles/a.jpg",
                "https://cdn.example.invalid/seed/food-1.jpg"}) {
            mvc.perform(post("/api/v1/articles").with(as(me)).contentType(MediaType.APPLICATION_JSON).content(article(ok)))
                    .andExpect(status().isCreated());
        }
        assertEquals(2, articlesOf(me));
    }
}
