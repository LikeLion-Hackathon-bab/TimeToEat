package com.example.timetoeat.domain.invitation.domain;

public enum InvitationStatus {
    PENDING,
    APPROVED,
    REJECTED,
    /** 수락 뒤 대기실에서 한쪽이 나감(F46), 또는 대기 중에 보낸 사람이 취소함(#344). */
    CANCELLED,
    /** 응답 마감(expires_at)까지 받은 사람이 답하지 않음(#344). */
    EXPIRED
}
