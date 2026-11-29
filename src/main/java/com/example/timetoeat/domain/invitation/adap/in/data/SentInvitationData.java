package com.example.timetoeat.domain.invitation.adap.in.data;

import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;

import java.time.LocalDateTime;

/** 보낸 초대 한 건(#344). status 는 저장된 값이다. 마감 지남 판단은 서비스가 한다. */
public record SentInvitationData(
    InvitationId invitationId,
    Long inviteeId,
    String inviteeName,
    String inviteeProfileImageUrl,
    String message,
    InvitationStatus status,
    LocalDateTime createdAt,
    LocalDateTime expiresAt
) {
}
