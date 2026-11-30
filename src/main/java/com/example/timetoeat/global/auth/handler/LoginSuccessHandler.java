package com.example.timetoeat.global.auth.handler;

import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.util.CookieUtil;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Slf4j
@RequiredArgsConstructor
@Component
public class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final JwtService jwtService;
    private final MemberPreferenceProfileRepository preferenceProfiles;
    private final MemberFoodPreferenceRepository foodPreferences;
    @org.springframework.beans.factory.annotation.Value("${CLIENT_LOGIN_REDIRECT:https://bab-muk-dang-client.vercel.app/}")
    private String loginRedirect;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        CustomOauth2User principal = (CustomOauth2User) authentication.getPrincipal();


        // 이 브라우저가 들고 있던 이전 로그인(같은 계정이든 다른 계정이든)의 기기 행을 지운다.
        CookieUtil.getCookie(request, CookieUtil.REFRESH_TOKEN_COOKIE_NAME)
                .ifPresent(c -> jwtService.retireQuietly(c.getValue()));
        CookieUtil.deleteCookie(request, response, CookieUtil.REFRESH_TOKEN_COOKIE_NAME);

        TokenDto tokenDto = jwtService.doTokenGenerationProcess(principal);

        CookieUtil.addCookie(
                response,
                CookieUtil.REFRESH_TOKEN_COOKIE_NAME,
                tokenDto.getRefreshToken(),
                (int) java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(tokenDto.getRefreshTokenMaxAge())
        );

        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        response.addHeader("X-Access-Token", tokenDto.getAccessToken());

        response.sendRedirect(needsOnboarding(principal)
                ? java.net.URI.create(loginRedirect).resolve("/onboarding").toString()
                : loginRedirect);
    }

    /**
     * 가입 입력(이름·선호·알레르기)을 한 번도 저장하지 않은 회원인지.
     * 계정이 이번에 만들어졌는지만 보면, 입력 도중 나갔다가 다시 로그인한 회원이 홈으로 들어간다(#304).
     * 가입 저장은 취향 프로필 행을 만든다. 그 행 없이 취향만 넣어 둔 회원(시연 계정 등)은 마친 것으로 본다.
     */
    private boolean needsOnboarding(CustomOauth2User principal) {
        if (principal.isSignupRequired()) return true;
        Long memberId = principal.getMemberId();
        if (memberId == null) return false;
        return !preferenceProfiles.existsById(memberId) && !foodPreferences.existsByMember_Id(memberId);
    }
}
