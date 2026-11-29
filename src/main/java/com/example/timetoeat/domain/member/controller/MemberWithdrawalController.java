package com.example.timetoeat.domain.member.controller;

import com.example.timetoeat.domain.member.dto.request.WithdrawRequest;
import com.example.timetoeat.domain.member.dto.response.WithdrawalPreviewResponse;
import com.example.timetoeat.domain.member.service.MemberWithdrawalService;
import com.example.timetoeat.global.auth.util.CookieUtil;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "회원 탈퇴")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/members/me")
public class MemberWithdrawalController {
    private final MemberWithdrawalService service;

    @Operation(summary = "탈퇴하면 사라지는 것과 다시 로그인이 필요한지")
    @GetMapping("/withdrawal")
    public ApiResponse<WithdrawalPreviewResponse> preview(
            @AuthenticationPrincipal(expression = "memberId") Long memberId, HttpServletRequest request) {
        return ApiResponse.success(service.preview(memberId, refreshCookie(request)));
    }

    @Operation(summary = "회원 탈퇴(최근 10분 안 로그인한 기기에서만)")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@AuthenticationPrincipal(expression = "memberId") Long memberId,
                         @RequestBody(required = false) WithdrawRequest body,
                         HttpServletRequest request, HttpServletResponse response) {
        boolean confirmed = body != null && Boolean.TRUE.equals(body.confirmed());
        service.withdraw(memberId, refreshCookie(request), confirmed, body == null ? null : body.reason());
        CookieUtil.deleteCookie(request, response, CookieUtil.REFRESH_TOKEN_COOKIE_NAME);
    }

    private static String refreshCookie(HttpServletRequest request) {
        return CookieUtil.getCookie(request, CookieUtil.REFRESH_TOKEN_COOKIE_NAME)
                .map(jakarta.servlet.http.Cookie::getValue).orElse(null);
    }
}
