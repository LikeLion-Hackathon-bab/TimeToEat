package com.example.timetoeat.global.auth;

import com.example.timetoeat.global.auth.model.CustomOauth2User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** @LoginMemberId 가 예전 @AuthenticationPrincipal(expression = "memberId") 와 같은 값을 주는지 본다. */
class LoginMemberIdTest {

    private final AuthenticationPrincipalArgumentResolver resolver = new AuthenticationPrincipalArgumentResolver();

    @SuppressWarnings("unused")
    void handler(@LoginMemberId Long meId, @AuthenticationPrincipal(expression = "memberId") Long before) {}

    private MethodParameter param(int index) throws Exception {
        return new MethodParameter(getClass().getDeclaredMethod("handler", Long.class, Long.class), index);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 로그인한_회원_id_를_예전_표현식과_같게_준다() throws Exception {
        CustomOauth2User user = mock(CustomOauth2User.class);
        when(user.getMemberId()).thenReturn(42L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));

        assertThat(resolver.supportsParameter(param(0))).isTrue();
        assertThat(resolver.resolveArgument(param(0), null, null, null)).isEqualTo(42L);
        assertThat(resolver.resolveArgument(param(0), null, null, null))
                .isEqualTo(resolver.resolveArgument(param(1), null, null, null));
    }

    @Test
    void 인증이_없으면_null() throws Exception {
        assertThat(resolver.resolveArgument(param(0), null, null, null)).isNull();
        assertThat(resolver.resolveArgument(param(1), null, null, null)).isNull();
    }
}
