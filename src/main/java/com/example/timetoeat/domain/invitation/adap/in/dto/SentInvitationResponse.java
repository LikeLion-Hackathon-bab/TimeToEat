package com.example.timetoeat.domain.invitation.adap.in.dto;

import java.time.LocalDateTime;

/**
 * 보낸 초대 한 건(#344). status: PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED.
 * 마감이 지난 대기 중 초대는 정리 전에도 EXPIRED 로 준다. hasMeeting: 수락 뒤 약속 결과가 저장됐다(밥약 상세로 간다).
 */
public record SentInvitationResponse(
    Long invitationId,
    Long inviteeId,
    String inviteeName,
    String inviteeProfileImageUrl,
    String message,
    String status,
    LocalDateTime createdAt,
    LocalDateTime expiresAt,
    boolean hasMeeting,
    /** 그룹 초대(#399)면 그룹 id, 1:1 초대면 null */
    Long groupId
) {
}
