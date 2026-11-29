package com.example.timetoeat.domain.invitation.adap.in.dto;

import java.time.LocalDateTime;

/** 받은 초대 한 건. createdAt·expiresAt(응답 마감)은 #344 에서 더함. */
public record InvitationListResponse(
    Long invitationId,
    String inviterName,
    String inviterProfileImageUrl,
    String message,
    LocalDateTime createdAt,
    LocalDateTime expiresAt
) {
}
