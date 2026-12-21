package com.example.timetoeat.global.auth.handler;

import com.example.timetoeat.domain.member.service.OnboardingStatus;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 카카오 로그인 뒤 어디로 보내는지: 가입 입력을 저장한 적 없는 회원은 다시 로그인해도 /onboarding (#304). */
class LoginSuccessHandlerTest {
    private static final long MEMBER = 7L;
    private final JwtService jwt = mock(JwtService.class);
    private final MemberPreferenceProfileRepository profiles = mock(MemberPreferenceProfileRepository.class);
    private final MemberFoodPreferenceRepository foods = mock(MemberFoodPreferenceRepository.class);
    private final LoginSuccessHandler handler = new LoginSuccessHandler(jwt, new OnboardingStatus(profiles, foods));

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(handler, "loginRedirect", "https://app.example/");
        when(jwt.doTokenGenerationProcess(any()))
                .thenReturn(TokenDto.builder().accessToken("a").refreshToken("r").refreshTokenMaxAge(1000).build());
    }

    private String redirectFor(boolean accountJustCreated) throws Exception {
        var user = new CustomOauth2User(
                Oauth2UserInfo.fromJwt(MEMBER, "qa", "qa@qa.test", Role.ROLE_MEMBER), null, accountJustCreated);
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return response.getRedirectedUrl();
    }

    @Test
    void firstLoginGoesToOnboarding() throws Exception {
        assertEquals("https://app.example/onboarding", redirectFor(true));
    }

    @Test
    void reloginWithoutSavedOnboardingGoesToOnboarding() throws Exception {
        when(profiles.existsById(MEMBER)).thenReturn(false);
        when(foods.existsByMember_Id(MEMBER)).thenReturn(false);
        assertEquals("https://app.example/onboarding", redirectFor(false));
    }

    @Test
    void reloginAfterOnboardingGoesHome() throws Exception {
        when(profiles.existsById(MEMBER)).thenReturn(true);
        assertEquals("https://app.example/", redirectFor(false));
    }

    @Test
    void memberWithPreferencesButNoProfileRowGoesHome() throws Exception {
        when(profiles.existsById(MEMBER)).thenReturn(false);
        when(foods.existsByMember_Id(MEMBER)).thenReturn(true);
        assertEquals("https://app.example/", redirectFor(false));
    }

    // 사장님 웹(kakao-owner)으로 들어오면 가입 입력 여부와 상관없이 사장님 웹으로 보낸다
    @Test
    void ownerLoginGoesToOwnerWeb() throws Exception {
        ReflectionTestUtils.setField(handler, "ownerLoginRedirect", "https://owner.example/");
        var user = new CustomOauth2User(
                Oauth2UserInfo.fromJwt(MEMBER, "qa", "qa@qa.test", Role.ROLE_MEMBER), null, true);
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new OAuth2AuthenticationToken(user, user.getAuthorities(), "kakao-owner"));
        assertEquals("https://owner.example/", response.getRedirectedUrl());
    }

    @Test
    void ownerLoginWithoutOwnerAddressFallsBackToApp() throws Exception {
        var user = new CustomOauth2User(
                Oauth2UserInfo.fromJwt(MEMBER, "qa", "qa@qa.test", Role.ROLE_MEMBER), null, true);
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new OAuth2AuthenticationToken(user, user.getAuthorities(), "kakao-owner"));
        assertEquals("https://app.example/onboarding", response.getRedirectedUrl());
    }

    @Test
    void appKakaoLoginIgnoresOwnerAddress() throws Exception {
        ReflectionTestUtils.setField(handler, "ownerLoginRedirect", "https://owner.example/");
        when(profiles.existsById(MEMBER)).thenReturn(true);
        var user = new CustomOauth2User(
                Oauth2UserInfo.fromJwt(MEMBER, "qa", "qa@qa.test", Role.ROLE_MEMBER), null, false);
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new OAuth2AuthenticationToken(user, user.getAuthorities(), "kakao"));
        assertEquals("https://app.example/", response.getRedirectedUrl());
    }
}
