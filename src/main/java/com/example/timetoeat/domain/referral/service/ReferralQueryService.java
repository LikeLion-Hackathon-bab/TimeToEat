package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.referral.dto.response.ReferralItemResponse;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReferralQueryService {

    private final ReferralCodeRepository referralRepo;
    private final MemberJpaRepository memberRepo;
    private final ReferralRewardService rewards;

    public List<ReferralItemResponse> getMyReferrals(Long meId) {
        MemberEntity me = memberRepo.findById(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        return referralRepo.findAllByInviter_IdOrderByCreatedAtDesc(me.getId())
                .stream().map(ReferralItemResponse::from).toList();
    }

    /** 추천 현황(#354): 내가 가입할 때 쓴 추천과 내 코드로 가입한 사람들 */
    public com.example.timetoeat.domain.referral.dto.response.ReferralStatusResponse getMyStatus(Long meId) {
        MemberEntity me = memberRepo.findById(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
        var invited = referralRepo.findByUsedBy_Id(me.getId())
                .map(r -> new com.example.timetoeat.domain.referral.dto.response.ReferralStatusResponse.Invited(
                        r.getInviter().getUsername(), r.getRewardStatus(), r.getUsedAt(), rewards.deadlineOf(r), r.getRewardedAt()))
                .orElse(null);
        var invitees = referralRepo.findAllByInviter_IdOrderByCreatedAtDesc(me.getId()).stream()
                .filter(r -> r.getUsedBy() != null)
                .sorted(java.util.Comparator.comparing(com.example.timetoeat.domain.referral.entity.ReferralCode::getUsedAt).reversed())
                .map(r -> new com.example.timetoeat.domain.referral.dto.response.ReferralStatusResponse.Invitee(
                        r.getUsedBy().getId(), r.getUsedBy().getUsername(), r.getRewardStatus(), r.getUsedAt(),
                        rewards.deadlineOf(r), r.getRewardedAt(), r.getInviterCouponId() != null))
                .toList();
        long rewarded = invitees.stream().filter(com.example.timetoeat.domain.referral.dto.response.ReferralStatusResponse.Invitee::isInviterRewarded).count();
        return new com.example.timetoeat.domain.referral.dto.response.ReferralStatusResponse(
                invited, invitees, rewarded, rewards.inviterRewardLimit(), rewards.qualifyDays());
    }
}
