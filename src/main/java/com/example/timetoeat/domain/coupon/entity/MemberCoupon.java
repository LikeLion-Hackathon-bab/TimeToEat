package com.example.timetoeat.domain.coupon.entity;

import com.example.timetoeat.domain.coupon.dto.response.CouponResponse.CouponType;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

/**
 * 회원 쿠폰함의 쿠폰 1장(F75·F76). 이전에는 Spring 메모리(Map)에 있어 재시작하면 받은 보상 쿠폰과 사용 처리가 사라졌고,
 * id를 System.currentTimeMillis() 로 만들어 같은 밀리초 두 장이 같은 id가 됐다. 이제 DB 행이고 id는 AUTO_INCREMENT.
 * 스키마: db/member_coupon.sql (운영 ddl-auto=validate).
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "member_coupon",
        indexes = @Index(name = "idx_member_coupon_member", columnList = "member_id"),
        // 같은 보상(예: REFERRAL:12:INVITEE)은 한 장만. NULL 은 여러 행 가능(#354)
        uniqueConstraints = @UniqueConstraint(name = "uk_member_coupon_source_key", columnNames = "source_key"))
@Entity
public class MemberCoupon extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    @Column(name = "title", nullable = false, length = 100)
    private String title;

    @Column(name = "shop_name", nullable = false, length = 100)
    private String shopName;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false)
    private CouponType type;

    @Column(name = "condition_text", nullable = false)
    private String conditionText;

    /** 이 날짜까지 사용 가능(당일 포함) */
    @Column(name = "expires_at", nullable = false)
    private LocalDate expiresAt;

    @Column(name = "used_at")
    private LocalDateTime usedAt;

    @Column(name = "thumbnail_url", length = 500)
    private String thumbnailUrl;

    /** 이 가맹점에서만 사용. NULL = 모든 가맹점(#355) */
    @Column(name = "merchant_id")
    private Long merchantId;

    /** 이 날짜부터 사용(KST). NULL = 발급 즉시 */
    @Column(name = "valid_from")
    private LocalDate validFrom;

    /** 하루 중 사용 시간대(KST). 둘 다 있을 때만 적용, until 은 그 시각 전까지. from > until 이면 자정을 넘긴다 */
    @Column(name = "usable_from")
    private java.time.LocalTime usableFrom;

    @Column(name = "usable_until")
    private java.time.LocalTime usableUntil;

    /** 최소 주문 금액(원). 직원이 확인하고 체크한다. 결제는 다루지 않는다 */
    @Column(name = "min_order_amount")
    private Integer minOrderAmount;

    /** 지급 키. 어떤 보상으로 나간 쿠폰인지. 같은 키로 두 번 발급되지 않는다(#354). */
    @Column(name = "source_key", length = 64)
    private String sourceKey;

    @Builder
    private MemberCoupon(MemberEntity member, String title, String shopName, CouponType type,
                         String conditionText, LocalDate expiresAt, LocalDateTime usedAt, String thumbnailUrl,
                         String sourceKey) {
        this.member = member;
        this.title = title;
        this.shopName = shopName;
        this.type = type;
        this.conditionText = conditionText;
        this.expiresAt = expiresAt;
        this.usedAt = usedAt;
        this.thumbnailUrl = thumbnailUrl;
        this.sourceKey = sourceKey;
    }

    public boolean isUsed() { return usedAt != null; }

    public boolean isExpired(LocalDate today) { return expiresAt.isBefore(today); }
}
