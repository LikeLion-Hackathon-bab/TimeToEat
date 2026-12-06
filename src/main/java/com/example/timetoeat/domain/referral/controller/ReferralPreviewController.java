package com.example.timetoeat.domain.referral.controller;

import com.example.timetoeat.domain.referral.dto.response.ReferralPreviewResponse;
import com.example.timetoeat.domain.referral.service.ReferralPreviewService;
import com.example.timetoeat.global.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 초대 링크 도착 화면(A-08). 로그인 전에 부르므로 인증 없이 연다(SecurityConfig). */
@RestController
@RequestMapping("/api/v1/referrals")
@RequiredArgsConstructor
public class ReferralPreviewController {

    private final ReferralPreviewService previewService;

    @GetMapping("/preview")
    public ApiResponse<ReferralPreviewResponse> preview(@RequestParam(required = false) String code) {
        return ApiResponse.success(previewService.preview(code));
    }
}
