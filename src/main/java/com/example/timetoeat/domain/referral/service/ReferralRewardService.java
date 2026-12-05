package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.referral.entity.ReferralCode;
import com.example.timetoeat.domain.referral.entity.ReferralRewardStatus;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.domain.reward.entity.RewardStock;
import com.example.timetoeat.domain.reward.service.RewardStockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 추천 보상(#354). 코드 등록(PENDING)만으로는 주지 않고, 가입한 사람이 등록 뒤 정한 기간 안에 첫 식사 인증 글을 올리면
 * 두 사람에게 쿠폰을 한 장씩 준다(REWARDED). 식사로 확인된 글만 친다(숨김 아님 + 음식 인식 또는 메뉴 고름). 재고가 없으면 QUALIFIED 로 두고 재고가 생기면 다시 시도한다.
 *
 * 부르는 곳: 글 작성·식사 확인 커밋 뒤({@link ReferralRewardListener}), 놓친 건 다시 보기({@link ReferralRewardSweeper}).
 * 둘이 같은 추천을 동시에 처리해도 추천 행을 먼저 잠그고 상태를 다시 읽으므로 한 번만 지급한다.
 * 쿠폰의 지급 키(REFERRAL:{id}:INVITEE/INVITER)와 유일 제약이 마지막으로 막는다.
 * 잠금 순서는 코드 등록과 같다: 추천 행 → 회원 행.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReferralRewardService {

    private final ReferralCodeRepository referrals;
    private final ArticleRepository articles;
    private final MemberJpaRepository members;
    private final RewardStockService stock;
    private final CouponCommandService coupons;
    private final Clock clock;

    /** 등록 뒤 이 기간 안에 첫 식사 인증을 해야 보상한다 */
    @Value("${app.referral.qualify-days:30}")
    private int qualifyDays = 30;

    /** 초대한 사람이 보상 쿠폰을 받을 수 있는 추천 수. 넘으면 가입한 사람만 받는다 */
    @Value("${app.referral.inviter-reward-limit:20}")
    private int inviterRewardLimit = 20;

    public int qualifyDays() { return qualifyDays; }
    public int inviterRewardLimit() { return inviterRewardLimit; }

    public LocalDateTime deadlineOf(ReferralCode ref) {
        return ref.getUsedAt() == null ? null : ref.getUsedAt().plusDays(qualifyDays);
    }

    /** 추천 하나를 지금 상태에 맞게 한 단계 진행한다. 처리 뒤 상태를 돌려준다(없는 추천이면 null). */
    // READ COMMITTED: 초대한 사람 행 잠금을 기다린 뒤의 상한 계산이 방금 커밋된 다른 보상을 본다.
    // REPEATABLE READ 는 트랜잭션 처음 스냅숏을 봐서 동시 보상이 상한을 넘었다(리뷰 M1).
    // 잠금 읽기로 세면 다른 추천 행 잠금과 엇갈려 교착이 났다.
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public ReferralRewardStatus process(Long referralId) {
        ReferralCode ref = referrals.findForUpdateById(referralId).orElse(null);
        if (ref == null || ref.getUsedBy() == null) return null;
        LocalDateTime now = LocalDateTime.now(clock);

        // 가입한 사람이 탈퇴·정지됐으면 보상하지 않는다(기다리던 것은 EXPIRED 로 끝낸다)
        if (!ref.getUsedBy().isActive()) {
            if (ref.getRewardStatus() == ReferralRewardStatus.PENDING
                    || ref.getRewardStatus() == ReferralRewardStatus.QUALIFIED) ref.markExpired();
            return ref.getRewardStatus();
        }
        if (ref.getRewardStatus() == ReferralRewardStatus.PENDING) {
            LocalDateTime deadline = deadlineOf(ref);
            // 아무 사진이 아니라 식사로 확인된 글만 친다. 사진 인식이 끝나거나 메뉴를 고른 뒤 다시 불린다(MealVerifiedEvent).
            boolean posted = articles.existsMealVerifiedBetween(
                    ref.getUsedBy().getId(), ref.getUsedAt(), deadline);
            if (!posted) {
                if (now.isAfter(deadline)) ref.markExpired();
                return ref.getRewardStatus();
            }
            ref.markQualified(now);
        }
        if (ref.getRewardStatus() == ReferralRewardStatus.QUALIFIED) reward(ref, now);
        return ref.getRewardStatus();
    }

    private void reward(ReferralCode ref, LocalDateTime now) {
        if (!stock.tryTake(RewardStock.REFERRAL)) {
            log.info("referral reward waiting for stock referralId={}", ref.getId());
            return; // QUALIFIED 그대로. 재고를 채우면 주기 점검이 다시 준다
        }
        Long inviteeId = ref.getUsedBy().getId();
        Long inviterId = ref.getInviter().getId();
        // 한 초대한 사람의 추천 여러 건이 동시에 보상될 때 상한 확인을 한 줄로 세운다
        boolean inviterActive = members.findByIdForUpdate(inviterId).map(m -> m.isActive()).orElse(false);

        Long inviteeCoupon = coupons.issueRewardCoupon(inviteeId, "INVITE", "REFERRAL:" + ref.getId() + ":INVITEE").getCouponId();
        Long inviterCoupon = null;
        // 초대한 사람이 탈퇴·정지됐으면 가입한 사람만 받는다
        if (inviterActive && referrals.countByInviter_IdAndInviterCouponIdIsNotNull(inviterId) < inviterRewardLimit) {
            inviterCoupon = coupons.issueRewardCoupon(inviterId, "INVITE", "REFERRAL:" + ref.getId() + ":INVITER").getCouponId();
        } else {
            log.info("referral inviter reward limit reached inviterId={} referralId={}", inviterId, ref.getId());
        }
        ref.markRewarded(now, inviteeCoupon, inviterCoupon);
    }
}
