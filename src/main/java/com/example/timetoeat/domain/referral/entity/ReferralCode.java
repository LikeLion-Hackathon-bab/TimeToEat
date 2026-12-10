package com.example.timetoeat.domain.referral.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "referral_code",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_referral_code_code", columnNames = "code"),
                // 한 회원은 추천 코드를 한 번만 등록(동시 요청도 DB에서 막힘). NULL(미사용 코드)은 여러 행 가능.
                @UniqueConstraint(name = "uk_referral_code_used_by", columnNames = "used_by_id")
        },
        // 보상 주기 점검(ReferralRewardSweeper)용. 운영 DB 는 db/referral_reward.sql 이 만든다. 시험 DB 도 같은 모양이 되게 적는다
        indexes = @Index(name = "idx_referral_code_reward_status", columnList = "reward_status"))
@Entity
public class ReferralCode extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 추천인(초대한 사람)
    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "inviter_id", nullable = false)
    private MemberEntity inviter;

    // 공유되는 추천 코드 (쿼리파라미터로 사용)
    @Column(name = "code", nullable = false, length = 16, unique = true)
    private String code;

    // 만료시각(KST)
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    // 수령자(가입 완료 후 추천 코드 등록한 사람)
    @ManyToOne(fetch = LAZY)
    @JoinColumn(name = "used_by_id")
    private MemberEntity usedBy;

    // 수령 시각
    private LocalDateTime usedAt;

    // 보상 상태(#354). NULL = 아직 아무도 등록하지 않은 코드
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "reward_status", length = 16)
    private ReferralRewardStatus rewardStatus;

    // 가입한 사람이 첫 식사 인증을 한 시각
    @Column(name = "qualified_at")
    private LocalDateTime qualifiedAt;

    // 보상 쿠폰을 준 시각
    @Column(name = "rewarded_at")
    private LocalDateTime rewardedAt;

    // 준 쿠폰. 초대한 사람 쪽은 상한을 넘으면 NULL 로 남는다
    @Column(name = "inviter_coupon_id")
    private Long inviterCouponId;

    @Column(name = "invitee_coupon_id")
    private Long inviteeCouponId;

    @Builder
    private ReferralCode(MemberEntity inviter, String code, LocalDateTime expiresAt) {
        this.inviter = inviter;
        this.code = code;
        this.expiresAt = expiresAt;
    }

    public boolean isExpired(LocalDateTime now) { return now.isAfter(expiresAt); }
    public boolean isUsed() { return usedBy != null; }

    public void markUsed(MemberEntity receiver, LocalDateTime when) {
        this.usedBy = receiver;
        this.usedAt = when;
        this.rewardStatus = ReferralRewardStatus.PENDING; // 가입만으로는 보상하지 않는다(#354)
    }

    public void markQualified(LocalDateTime when) {
        this.rewardStatus = ReferralRewardStatus.QUALIFIED;
        this.qualifiedAt = when;
    }

    public void markRewarded(LocalDateTime when, Long inviteeCouponId, Long inviterCouponId) {
        this.rewardStatus = ReferralRewardStatus.REWARDED;
        this.rewardedAt = when;
        this.inviteeCouponId = inviteeCouponId;
        this.inviterCouponId = inviterCouponId;
    }

    public void markExpired() {
        this.rewardStatus = ReferralRewardStatus.EXPIRED;
    }

    /** 친구 맺기는 되지만 보상 대상은 아니다(오래된 회원·서로 등록·재가입) */
    public void markIneligible() {
        this.rewardStatus = ReferralRewardStatus.INELIGIBLE;
    }
}
