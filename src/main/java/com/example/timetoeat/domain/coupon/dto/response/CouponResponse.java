package com.example.timetoeat.domain.coupon.dto.response;

import lombok.*;

import java.time.LocalDate;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CouponResponse {

    private Long couponId;
    private String title;
    private String shopName;
    private CouponType type;  // DISCOUNT(할인 쿠폰) / SERVICE(서비스 쿠폰)
    private String condition;  // 사용조건 요약
    private LocalDate expiresAt;  // 유효기간
    private boolean used;  // 사용 여부
    private String thumbnailUrl;  // 썸네일
    // 사용 조건(#355). 비어 있으면 조건 없음
    private LocalDate validFrom;  // 이 날짜부터
    private java.time.LocalTime usableFrom;  // 하루 중 사용 시작
    private java.time.LocalTime usableUntil;  // 하루 중 사용 끝(이 시각 전까지)
    private Integer minOrderAmount;  // 최소 주문 금액(원)
    private boolean merchantOnly;  // 특정 가맹점 전용

    @Builder
    private CouponResponse(Long couponId, String title, String shopName, CouponType type,
                           String condition, LocalDate expiresAt, boolean used, String thumbnailUrl,
                           LocalDate validFrom, java.time.LocalTime usableFrom, java.time.LocalTime usableUntil,
                           Integer minOrderAmount, boolean merchantOnly) {
        this.couponId = couponId;
        this.title = title;
        this.shopName = shopName;
        this.type = type;
        this.condition = condition;
        this.expiresAt = expiresAt;
        this.used = used;
        this.thumbnailUrl = thumbnailUrl;
        this.validFrom = validFrom;
        this.usableFrom = usableFrom;
        this.usableUntil = usableUntil;
        this.minOrderAmount = minOrderAmount;
        this.merchantOnly = merchantOnly;
    }

    public enum CouponType { DISCOUNT, SERVICE }
}
