package com.example.timetoeat.domain.plans.meeting;

/** 확정된 밥약의 상태. 취소된 밥약은 지우지 않고 남긴다(목록에 '취소됨'으로 보이고, 리마인더·재확정 대상에서 빠진다). */
public enum MeetingStatus {
    CONFIRMED,
    CANCELLED;

    /** 취소 사유. BY_MEMBER: 누군가 취소함. TOO_FEW_MEMBERS: 참여자가 모두 빠져 혼자 남음. */
    public enum CancelReason { BY_MEMBER, TOO_FEW_MEMBERS }
}
