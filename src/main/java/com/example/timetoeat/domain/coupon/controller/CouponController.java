package com.example.timetoeat.domain.coupon.controller;

import com.example.timetoeat.domain.coupon.dto.response.CouponResponse;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.coupon.service.CouponQueryService;
import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.domain.coupon.model.CouponStatus;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Validated
@RestController
@RequestMapping("/api/v1/coupons")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class CouponController {

    private final CouponQueryService couponQueryService;
    private final CouponCommandService couponCommandService;
    private final com.example.timetoeat.domain.coupon.service.CouponRedemptionService redemptionService;

    // 쿠폰함 조회: status = <UNUSED / USED>
    @GetMapping("/me")
    public ApiResponse<List<CouponResponse>> getMyCoupons(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @RequestParam(required = false) CouponStatus status
    ) {
        return ApiResponse.success(couponQueryService.getMyCoupons(meId, status));
    }


    // 쿠폰 사용 처리
    @PostMapping("/{couponId}/use")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void use(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PathVariable @Positive Long couponId
    ) {
        couponCommandService.use(meId, couponId);
    }

    // 사용 코드 받기(#355): 6자리, 120초. 아직 사용 처리되지 않는다(가맹점 직원이 승인해야 사용)
    @PostMapping("/{couponId}/redemptions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<com.example.timetoeat.domain.coupon.dto.response.RedemptionResponse> startRedemption(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PathVariable @Positive Long couponId
    ) {
        return ApiResponse.success(redemptionService.start(meId, couponId));
    }

    // 가장 최근 사용 코드 상태(PENDING·APPROVED·CANCELLED·EXPIRED). 받은 적 없으면 data=null
    @GetMapping("/{couponId}/redemptions/current")
    public ApiResponse<com.example.timetoeat.domain.coupon.dto.response.RedemptionResponse> currentRedemption(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PathVariable @Positive Long couponId
    ) {
        return ApiResponse.success(redemptionService.current(meId, couponId));
    }

    // 진행 중 사용 코드 취소
    @DeleteMapping("/{couponId}/redemptions/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelRedemption(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PathVariable @Positive Long couponId
    ) {
        redemptionService.cancel(meId, couponId);
    }
}
