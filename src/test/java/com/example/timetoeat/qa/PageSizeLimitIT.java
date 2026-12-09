package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 화면이 넘기는 페이지 크기는 50 을 넘지 않는다(Q-5). 기본 상한 2000 이면 ?size=2000 으로 글 2000개를 한 번에 읽었다.
 * 화면이 쓰는 값(10·20·30)은 그대로 통한다.
 */
@AutoConfigureMockMvc
class PageSizeLimitIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    private final JsonMapper json = JsonMapper.builder().build();

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** 응답 어딘가의 페이지 크기(Page 직렬화 모양과 상관없이 "size" 를 찾는다). */
    private int size(String url, long me) throws Exception {
        var res = mvc.perform(get(url).with(as(me))).andReturn().getResponse();
        assertEquals(200, res.getStatus(), url);
        JsonNode node = json.readTree(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).findValue("size");
        return node.asInt();
    }

    @Test
    void pageSizeIsCappedAt50() throws Exception {
        long me = member("페이지크기").getId();
        for (String path : new String[]{"/api/v1/members/me/articles", "/api/v1/members/" + me + "/articles",
                "/api/v1/articles/home", "/api/v1/articles/by-author/" + me, "/api/v1/inquiries/me"}) {
            assertEquals(50, size(path + "?size=2000", me), path + " size=2000");
            assertEquals(30, size(path + "?size=30", me), path + " size=30");
        }
    }
}
