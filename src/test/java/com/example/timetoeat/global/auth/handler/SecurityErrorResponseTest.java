package com.example.timetoeat.global.auth.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityErrorResponseTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 토큰_없이_부르면_401_JSON() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new Oauth2EntryPoint().commence(new MockHttpServletRequest(), response,
                new InsufficientAuthenticationException("no token"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/json");
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("REQUEST_003");
        assertThat(body.get("message").asText()).isNotBlank();
    }

    @Test
    void 권한이_없으면_403_JSON() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new JwtAccessDeniedHandler().handle(new MockHttpServletRequest(), response,
                new AccessDeniedException("denied"));

        assertThat(response.getStatus()).isEqualTo(403);
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("REQUEST_004");
        assertThat(body.get("message").asText()).isEqualTo("접근 권한이 없습니다.");
    }
}
