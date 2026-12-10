package com.example.timetoeat.domain.coupon.controller;

import com.example.timetoeat.domain.coupon.dto.response.CouponResponse;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.coupon.service.CouponQueryService;
import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.domain.coupon.model.CouponStatus;
import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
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

    @Value("${app.coupon.legacy-use-enabled:false}")
    private boolean legacyUseEnabled;

    // 쿠폰함 조회: status = <UNUSED / USED>
    @GetMapping("/me")
    public ApiResponse<List<CouponResponse>> getMyCoupons(
            @LoginMemberId Long meId,
            @RequestParam(required = false) CouponStatus status
    ) {
        return ApiResponse.success(couponQueryService.getMyCoupons(meId, status));
    }


    /**
     * 예전 본인 사용 처리. 직원 승인 없이 '사용됨'이 돼서 기본으로 닫는다(410). 화면은 사용 코드(/redemptions)만 부른다.
     * 보상 쿠폰은 모두 가맹점 없는 쿠폰이라 이 길로는 직원 승인(#355)을 건너뛸 수 있었다(SA-5).
     * 이미 설치된 예전 화면 때문에 급히 다시 열어야 하면 app.coupon.legacy-use-enabled=true.
     */
    @PostMapping("/{couponId}/use")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void use(
            @LoginMemberId Long meId,
            @PathVariable @Positive Long couponId
    ) {
        if (!legacyUseEnabled) throw new CustomException(CouponErrorCode.COUPON_LEGACY_USE_CLOSED);
        couponCommandService.use(meId, couponId);
    }

    // 사용 코드 받기(#355): 6자리, 120초. 아직 사용 처리되지 않는다(가맹점 직원이 승인해야 사용)
    @PostMapping("/{couponId}/redemptions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<com.example.timetoeat.domain.coupon.dto.response.RedemptionResponse> startRedemption(
            @LoginMemberId Long meId,
            @PathVariable @Positive Long couponId
    ) {
        return ApiResponse.success(redemptionService.start(meId, couponId));
    }

    // 가장 최근 사용 코드 상태(PENDING·APPROVED·CANCELLED·EXPIRED). 받은 적 없으면 data=null
    @GetMapping("/{couponId}/redemptions/current")
    public ApiResponse<com.example.timetoeat.domain.coupon.dto.response.RedemptionResponse> currentRedemption(
            @LoginMemberId Long meId,
            @PathVariable @Positive Long couponId
    ) {
        return ApiResponse.success(redemptionService.current(meId, couponId));
    }

    // 진행 중 사용 코드 취소
    @DeleteMapping("/{couponId}/redemptions/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelRedemption(
            @LoginMemberId Long meId,
            @PathVariable @Positive Long couponId
    ) {
        redemptionService.cancel(meId, couponId);
    }
}
