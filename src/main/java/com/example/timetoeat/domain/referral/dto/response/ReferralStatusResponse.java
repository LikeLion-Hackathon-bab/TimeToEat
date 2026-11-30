package com.example.timetoeat.domain.referral.dto.response;

import com.example.timetoeat.domain.referral.entity.ReferralRewardStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 추천 현황(#354). invited = 내가 다른 사람 코드로 가입한 관계(없으면 null), invitees = 내 코드로 가입한 사람들(최근 등록 순).
 * qualifyDeadline 까지 첫 식사 인증을 하면 보상한다.
 */
@Getter
@AllArgsConstructor
public class ReferralStatusResponse {

    private Invited invited;
    private List<Invitee> invitees;
    /** 초대한 사람으로 쿠폰을 받은 수 */
    private long inviterRewardedCount;
    /** 초대한 사람으로 쿠폰을 받을 수 있는 최대 수 */
    private int inviterRewardLimit;
    /** 등록 뒤 첫 식사 인증까지 기다리는 날 수 */
    private int qualifyDays;

    @Getter
    @AllArgsConstructor
    public static class Invited {
        private String inviterName;
        private ReferralRewardStatus status;
        private LocalDateTime registeredAt;
        private LocalDateTime qualifyDeadline;
        private LocalDateTime rewardedAt;
    }

    @Getter
    @AllArgsConstructor
    public static class Invitee {
        private Long memberId;
        private String userName;
        private ReferralRewardStatus status;
        private LocalDateTime registeredAt;
        private LocalDateTime qualifyDeadline;
        private LocalDateTime rewardedAt;
        /** 이 추천으로 초대한 사람(나)도 쿠폰을 받았는지. 상한을 넘으면 false */
        private boolean inviterRewarded;
    }
}
