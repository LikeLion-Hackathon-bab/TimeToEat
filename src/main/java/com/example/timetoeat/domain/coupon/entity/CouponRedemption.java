package com.example.timetoeat.domain.coupon.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 쿠폰 사용 코드 한 번(#355). 회원이 받은 6자리 코드를 가맹점 직원이 확인·승인한다.
 * 쓰고 있는 코드·쿠폰당 진행 중 코드·쿠폰당 승인은 각각 하나뿐이다. 이 제약은 식 열 유일 키로 DB 가 지킨다
 * (db/coupon_redemption.sql 4번, Hibernate 가 만들지 못해 엔티티에는 없다).
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "coupon_redemption", indexes = {
        @Index(name = "idx_coupon_redemption_coupon", columnList = "coupon_id"),
        @Index(name = "idx_coupon_redemption_status", columnList = "status, expires_at"),
        @Index(name = "idx_coupon_redemption_merchant", columnList = "merchant_id, approved_at")
})
public class CouponRedemption extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "coupon_id", nullable = false)
    private Long couponId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "code", nullable = false, length = 6)
    private String code;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private RedemptionStatus status;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "approved_by_id")
    private Long approvedById;

    @Column(name = "merchant_id")
    private Long merchantId;

    public CouponRedemption(Long couponId, Long memberId, String code, LocalDateTime expiresAt) {
        this.couponId = couponId;
        this.memberId = memberId;
        this.code = code;
        this.status = RedemptionStatus.PENDING;
        this.expiresAt = expiresAt;
    }

    /** 저장된 상태가 PENDING 이어도 시간이 지났으면 EXPIRED 로 본다 */
    public RedemptionStatus statusAt(LocalDateTime now) {
        if (status == RedemptionStatus.PENDING && !now.isBefore(expiresAt)) return RedemptionStatus.EXPIRED;
        return status;
    }
}
