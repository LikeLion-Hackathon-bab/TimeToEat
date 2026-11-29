package com.example.timetoeat.global.auth.filter;

import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtExceptionFilterTest {

    private final JwtExceptionFilter filter = new JwtExceptionFilter();

    private MockHttpServletResponse run(RuntimeException thrown) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> { throw thrown; };
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/members/me"), response, chain);
        return response;
    }

    @Test
    void 만료된_토큰은_401과_만료_코드로_답한다() throws Exception {
        MockHttpServletResponse response = run(new CustomException(GlobalErrorCode.EXPIRED_TOKEN));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("REQUEST_012");
    }

    @Test
    void 변조된_토큰은_401로_답한다() throws Exception {
        MockHttpServletResponse response = run(new CustomException(GlobalErrorCode.INVALID_TOKEN));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("REQUEST_010");
    }

    @Test
    void 인증과_상관없는_예외는_그대로_던진다() {
        CustomException other = new CustomException(GlobalErrorCode.INTERNAL_SERVER_ERROR);

        assertThatThrownBy(() -> run(other)).isSameAs(other);
    }
}
