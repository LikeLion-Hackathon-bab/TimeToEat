package com.example.timetoeat.domain.coupon.dto.response;

import com.example.timetoeat.domain.coupon.entity.CouponRedemption;
import com.example.timetoeat.domain.coupon.entity.RedemptionStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 회원이 보는 사용 코드 상태(#355). code 는 PENDING 일 때만 준다.
 * remainingSeconds 는 서버 시각 기준 남은 초(기기 시계가 틀려도 타이머가 맞게).
 */
@Getter
@AllArgsConstructor
public class RedemptionResponse {
    private Long redemptionId;
    private Long couponId;
    private RedemptionStatus status;
    private String code;
    private LocalDateTime expiresAt;
    private long remainingSeconds;
    private LocalDateTime approvedAt;

    public static RedemptionResponse of(CouponRedemption r, LocalDateTime now) {
        RedemptionStatus s = r.statusAt(now);
        long left = s == RedemptionStatus.PENDING ? Math.max(0, Duration.between(now, r.getExpiresAt()).toSeconds()) : 0;
        return new RedemptionResponse(r.getId(), r.getCouponId(), s, s == RedemptionStatus.PENDING ? r.getCode() : null,
                r.getExpiresAt(), left, r.getApprovedAt());
    }
}
