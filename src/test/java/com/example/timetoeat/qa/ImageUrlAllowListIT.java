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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 게시물·프로필 사진 주소는 허용 호스트(AI_IMAGE_ALLOWED_HOSTS)의 https 주소만 저장한다.
 * 다른 회원 화면에 그대로 뜨는 값이라 추적 픽셀·악성 주소를 막는다. 지금 프로필 사진(카카오 등)을 다시 보내는 것은 허용.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.ai.image-allowed-hosts=cdn.example.invalid")
class ImageUrlAllowListIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static String article(String url) {
        return "{\"imageUrl\":\"" + url + "\",\"mealTime\":\"12:00:00\",\"method\":\"CAMERA\"}";
    }

    private int articlesOf(long me) {
        return jdbc.queryForObject("select count(*) from article where author_id=?", Integer.class, me);
    }

    @Test
    void articleImageMustBeOnAllowedHttpsHost() throws Exception {
        long me = member("사진").getId();
        for (String bad : new String[]{"https://tracker.example/p.gif", "http://cdn.example.invalid/a.jpg", "uploads/a.jpg"}) {
            mvc.perform(post("/api/v1/articles").with(as(me)).contentType(MediaType.APPLICATION_JSON).content(article(bad)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_IMAGE_URL"));
        }
        assertEquals(0, articlesOf(me));
        mvc.perform(post("/api/v1/articles").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content(article("https://cdn.example.invalid/articles/a.jpg")))
                .andExpect(status().isCreated());
        assertEquals(1, articlesOf(me));
    }

    @Test
    void profileImageMustBeOnAllowedHostUnlessUnchanged() throws Exception {
        var m = member("프로필");
        jdbc.update("update member set profile_image_url=? where id=?", "http://k.kakaocdn.net/dn/kakao.jpg", m.getId());

        mvc.perform(patch("/api/v1/members/me/profile").with(as(m.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"프로필\",\"profileImageUrl\":\"https://tracker.example/p.gif\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PROFILE_IMAGE_URL"));
        assertEquals("http://k.kakaocdn.net/dn/kakao.jpg",
                jdbc.queryForObject("select profile_image_url from member where id=?", String.class, m.getId()));

        // 지금 값(카카오 기본 사진)을 그대로 보내면 통과
        mvc.perform(patch("/api/v1/members/me/profile").with(as(m.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"프로필\",\"profileImageUrl\":\"http://k.kakaocdn.net/dn/kakao.jpg\"}"))
                .andExpect(status().is2xxSuccessful());
        // 업로드 CDN 주소로 바꾸기, 비우기는 통과
        mvc.perform(patch("/api/v1/members/me/profile").with(as(m.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"프로필\",\"profileImageUrl\":\"https://cdn.example.invalid/profiles/p.png\"}"))
                .andExpect(status().is2xxSuccessful());
        assertEquals("https://cdn.example.invalid/profiles/p.png",
                jdbc.queryForObject("select profile_image_url from member where id=?", String.class, m.getId()));

        // 온보딩도 같은 규칙
        mvc.perform(post("/api/v1/onboarding").with(as(m.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"프로필\",\"profileImageUrl\":\"javascript:alert(1)\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PROFILE_IMAGE_URL"));
    }
}
