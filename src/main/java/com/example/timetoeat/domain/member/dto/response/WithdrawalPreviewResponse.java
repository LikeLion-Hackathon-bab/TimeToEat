package com.example.timetoeat.domain.member.dto.response;

/**
 * 탈퇴 화면에서 보여 줄 영향. 숫자는 탈퇴하면 사라지거나 정리되는 것들.
 * reauthRequired=true 면 탈퇴 전에 다시 로그인해야 한다(최근 10분 안 로그인한 기기만 탈퇴 가능).
 */
public record WithdrawalPreviewResponse(
        boolean reauthRequired,
        boolean demoAccount,
        long articles,
        long openPosts,
        long joinedRooms,
        long upcomingMeetings,
        long unusedCoupons,
        long friends
) {}
