package com.example.timetoeat.domain.merchant.controller;

import com.example.timetoeat.domain.merchant.dto.MerchantDtos.*;
import com.example.timetoeat.domain.merchant.service.MerchantRedemptionService;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

/** 가맹점 직원 화면(#355). 직원이 아닌 회원은 403 NOT_MERCHANT_STAFF. */
@Validated
@RestController
@RequestMapping("/api/v1/merchant")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class MerchantController {

    private final MerchantRedemptionService service;

    // 내 가맹점(직원이 아니면 403, 화면은 메뉴를 숨긴다)
    @GetMapping("/me")
    public ApiResponse<MeResponse> me(@AuthenticationPrincipal(expression = "memberId") Long meId) {
        return ApiResponse.success(service.me(meId));
    }

    // 손님 코드 확인(상태는 바꾸지 않음)
    @PostMapping("/redemptions/verify")
    public ApiResponse<VerifyResponse> verify(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                              @RequestBody @Valid VerifyRequest req) {
        return ApiResponse.success(service.verify(meId, req.getCode()));
    }

    // 승인 = 쿠폰 사용 처리
    @PostMapping("/redemptions/{redemptionId}/approve")
    public ApiResponse<ApproveResponse> approve(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                @PathVariable @Positive Long redemptionId,
                                                @RequestBody @Valid ApproveRequest req) {
        return ApiResponse.success(service.approve(meId, redemptionId, req.getCode(), req.isMinOrderConfirmed()));
    }

    // 사용 내역(기본 오늘, KST)
    @GetMapping("/redemptions")
    public ApiResponse<HistoryResponse> history(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                @RequestParam(required = false)
                                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(service.history(meId, date));
    }
}
