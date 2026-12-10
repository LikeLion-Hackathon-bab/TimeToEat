package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.config.JsonReadLimitConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SB-1: 실제 앱 설정에서 큰 본문은 413, 작은 본문은 원래대로 검사된다. Jackson 읽기 상한도 걸려 있다. */
class RequestBodyLimitIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JsonMapper jsonMapper;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static String inquiry(int contentChars) {
        return "{\"category\":\"BUG\",\"title\":\"큰 본문\",\"content\":\"" + "a".repeat(contentChars) + "\"}";
    }

    @Test
    void twoMegabyteBodyIs413() throws Exception {
        long me = member("본문큰").getId();
        mvc.perform(post("/api/v1/inquiries").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content(inquiry(2 * 1024 * 1024)))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_017"));
        assertThat(jdbc.queryForObject("select count(*) from inquiry where member_id=?", Integer.class, me)).isZero();
    }

    @Test
    void bigBodyWithoutLoginIs413BeforeAuth() throws Exception {
        mvc.perform(post("/api/v1/inquiries").contentType(MediaType.APPLICATION_JSON)
                        .content(inquiry(2 * 1024 * 1024)))
                .andExpect(status().isContentTooLarge());
    }

    @Test
    void bodyUnderLimitReachesValidation() throws Exception {
        long me = member("본문작음").getId();
        // 900 KB 는 필터를 지나 원래 입력 검사(내용 길이)에서 400 이 된다
        mvc.perform(post("/api/v1/inquiries").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content(inquiry(900 * 1024)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void appJsonMapperHasReadLimits() {
        StreamReadConstraints c = jsonMapper.tokenStreamFactory().streamReadConstraints();
        assertThat(c.getMaxDocumentLength()).isEqualTo(JsonReadLimitConfig.MAX_DOCUMENT_LENGTH);
        assertThat(c.getMaxStringLength()).isEqualTo(JsonReadLimitConfig.MAX_STRING_LENGTH);
    }
}
