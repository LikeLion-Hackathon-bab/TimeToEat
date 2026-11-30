package com.example.timetoeat.domain.invitation.adap.in.dto;

import java.time.LocalDateTime;

/**
 * 초대 한 건(#344). 보낸 사람·받은 사람만 본다. role: SENT(내가 보냄) | RECEIVED(내가 받음).
 * status 는 SentInvitationResponse 와 같다.
 */
public record InvitationDetailResponse(
    Long invitationId,
    String role,
    Long inviterId,
    String inviterName,
    String inviterProfileImageUrl,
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
