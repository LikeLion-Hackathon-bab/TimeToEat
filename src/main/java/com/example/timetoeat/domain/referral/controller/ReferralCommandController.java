package com.example.timetoeat.domain.referral.controller;

import com.example.timetoeat.domain.referral.service.ReferralCommandService;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@RequestMapping("/api/v1/referrals")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class ReferralCommandController {

    private final ReferralCommandService commandService;
    private final com.example.timetoeat.global.ratelimit.ActionLimiter actionLimiter;

    // 추천 코드 생성(링크 포함 반환). 회원마다 24시간에 20개까지(429 REFERRAL_CODE_TOO_MANY)
    @PostMapping
    public ApiResponse<?> create(@LoginMemberId Long meId) {
        actionLimiter.check(com.example.timetoeat.global.ratelimit.ActionType.REFERRAL_CODE, meId);
        return ApiResponse.success(commandService.create(meId));
    }

    // 추천 코드 수령(가입 완료 후, 로그인 상태에서 호출)
    @PostMapping("/redeem")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void redeem(
            @LoginMemberId Long meId,
            @RequestParam @NotBlank String code
    ) {
        commandService.redeem(meId, code);
    }
}
