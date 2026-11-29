package com.example.timetoeat.global.auth.api;

import com.example.timetoeat.global.auth.service.LogoutAllService;
import com.example.timetoeat.global.auth.util.CookieUtil;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 모든 기기 로그아웃. 로그인한 회원만 부른다(access 토큰 필요). */
@RequestMapping("api/v1/auth")
@RestController
@RequiredArgsConstructor
public class LogoutAllController {
    private final LogoutAllService logoutAllService;

    @PostMapping("/logout-all")
    public ApiResponse<Void> logoutAll(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        logoutAllService.logoutAll(memberId);

        // 이 기기도 로그아웃이다. 쿠키와 OAuth 세션을 이 기기 로그아웃과 똑같이 지운다.
        CookieUtil.deleteCookie(request, response, CookieUtil.REFRESH_TOKEN_COOKIE_NAME);
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException alreadyInvalidated) {
                // 이미 끝난 세션
            }
        }
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(AuthController.SESSION_COOKIE_NAME, "")
                .path("/").maxAge(0).httpOnly(true).build().toString());

        return ApiResponse.successMessage("모든 기기에서 로그아웃했어요.");
    }
}
