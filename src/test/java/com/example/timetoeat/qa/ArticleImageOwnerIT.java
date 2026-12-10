package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
 * 업로드 주소는 articles/{회원번호}/... 모양이다. 다른 회원 번호가 든 주소, 프로필 사진 주소(profiles/)로는 글을 만들지 못한다.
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

        String others = cdn + "/articles/" + a + "/2026-11-29/photo.jpg";
        mvc.perform(post("/api/v1/articles").with(as(b)).contentType(MediaType.APPLICATION_JSON).content(article(others)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_OWNED_IMAGE"));
        // 앞에 다른 경로(버킷 이름 등)가 붙어도 회원 번호를 본다
        mvc.perform(post("/api/v1/articles").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                        .content(article(cdn + "/bucket/articles/" + a + "/2026-11-29/photo.jpg")))
                .andExpect(status().isForbidden());
        // 글자나 숫자를 %xx 로 바꿔 써도 저장소는 같은 파일을 준다
        StringBuilder encodedId = new StringBuilder();
        for (char c : String.valueOf(a).toCharArray()) encodedId.append(String.format("%%%02X", (int) c));
        for (String path : new String[] {
                "/%61rticles/" + a + "/2026-11-29/photo.jpg",
                "/a%72ticles/" + a + "/2026-11-29/photo.jpg",
                "/articles/" + encodedId + "/2026-11-29/photo.jpg"}) {
            mvc.perform(post("/api/v1/articles").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                            .content(article(cdn + path)))
                    .andExpect(status().isForbidden());
        }
        assertEquals(0, articlesOf(b));

        mvc.perform(post("/api/v1/articles").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                        .content(article(cdn + "/articles/" + a + "/2026-11-29/photo.jpg")))
                .andExpect(status().isCreated());
        assertEquals(1, articlesOf(a));
    }

    /** 브라우저가 서버와 다르게 풀 수 있는 경로는 남의 사진을 가리킬 수 있어 400 으로 받지 않는다. */
    @Test
    void nonCanonicalPathsAreRejected() throws Exception {
        long a = member("피해자").getId();
        long b = member("우회").getId();
        String cdn = "https://cdn.example.invalid";
        for (String tricky : new String[]{
                cdn + "/articles/" + b + "/../" + a + "/d/u.jpg",
                cdn + "/articles/" + b + "/%2e%2e/" + a + "/d/u.jpg",
                cdn + "/articles/" + b + "/.%2e/" + a + "/d/u.jpg",
                cdn + "/articles/" + b + "/%2E%2E/" + a + "/d/u.jpg",
                cdn + "/%2e/articles/" + a + "/d/u.jpg",
                cdn + "/x/%2e%2e/articles/" + a + "/d/u.jpg",
                cdn + "/../articles/" + a + "/d/u.jpg",
                cdn + "/./articles/" + a + "/d/u.jpg",
                cdn + "//articles/" + a + "/d/u.jpg",
                cdn + "/articles%2F" + a + "%2Fd/u.jpg",
                cdn + "/articles/" + b + "%5c..%5c" + a + "/u.jpg"}) {
            mvc.perform(post("/api/v1/articles").with(as(b)).contentType(MediaType.APPLICATION_JSON).content(article(tricky)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_IMAGE_URL"));
        }
        assertEquals(0, articlesOf(b));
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

    /** RX-1: 같은 CDN 의 profiles/ 주소(남의 프로필 사진, 내 프로필 사진)로는 글을 만들지 못한다. */
    @Test
    void profileUploadPathsAreNotArticlePhotos() throws Exception {
        long a = member("프로필주인").getId();
        long b = member("글쓴이").getId();
        String cdn = "https://cdn.example.invalid";
        for (String url : new String[]{
                cdn + "/profiles/" + a + "/2026-12-10/face.jpg",
                cdn + "/bucket/profiles/" + a + "/2026-12-10/face.jpg",
                cdn + "/%70rofiles/" + a + "/2026-12-10/face.jpg",
                cdn + "/profiles/" + b + "/2026-12-10/face.jpg"}) {
            mvc.perform(post("/api/v1/articles").with(as(b)).contentType(MediaType.APPLICATION_JSON).content(article(url)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("NOT_OWNED_IMAGE"));
        }
        assertEquals(0, articlesOf(b));
    }
}
