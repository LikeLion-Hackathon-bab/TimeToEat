package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 닉네임에 줄바꿈·방향 바꾸기·0폭 문자를 넣으면 400, 소개는 숨은 문자만 지우고 저장. */
class NicknameTextIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    private final ObjectMapper json = new ObjectMapper();

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private String name(MemberEntity m) {
        return jdbc.queryForObject("select username from member where id=?", String.class, m.getId());
    }

    private org.springframework.test.web.servlet.ResultActions save(MemberEntity m, String userName, String bio) throws Exception {
        return mvc.perform(patch("/api/v1/members/me/profile").with(as(m)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(bio == null ? Map.of("userName", userName) : Map.of("userName", userName, "bio", bio))));
    }

    @Test
    void 숨은_문자_닉네임은_400_이고_이름이_그대로다() throws Exception {
        MemberEntity me = member("김민준");
        for (String bad : new String[]{"​​", "ㅤ", "관리자‮", "밥\n[공지] 계정 정지", "a" + "́".repeat(30)}) {
            save(me, bad, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_USERNAME"));
        }
        assertEquals("김민준", name(me));
    }

    @Test
    void 보통_닉네임과_이모지는_저장되고_소개의_숨은_문자는_지운다() throws Exception {
        MemberEntity me = member("최서연");
        save(me, " 밥먹자👍🏻 ", "안녕‮하세요\n반가워요").andExpect(status().is2xxSuccessful());
        assertEquals("밥먹자👍🏻", name(me));
        assertEquals("안녕하세요\n반가워요", jdbc.queryForObject("select bio from member where id=?", String.class, me.getId()));
    }
}
