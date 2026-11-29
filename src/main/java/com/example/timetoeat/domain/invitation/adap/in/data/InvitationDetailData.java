package com.example.timetoeat.domain.invitation.adap.in.data;

import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;

import java.time.LocalDateTime;

/** 초대 한 건과 두 회원 이름·사진(#344). */
public record InvitationDetailData(
    InvitationId invitationId,
    Long inviterId,
    String inviterName,
    String inviterProfileImageUrl,
    Long inviteeId,
    String inviteeName,
    String inviteeProfileImageUrl,
    String message,
    InvitationStatus status,
    LocalDateTime createdAt,
    LocalDateTime expiresAt
) {
}
