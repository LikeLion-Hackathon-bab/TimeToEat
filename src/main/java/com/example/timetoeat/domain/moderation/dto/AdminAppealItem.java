package com.example.timetoeat.domain.moderation.dto;

import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.moderation.entity.AppealStatus;

import java.time.LocalDateTime;

/** 관리자 이의 제기 목록 한 줄. suspendReason 은 정지할 때 관리자가 남긴 사유(관리자만 본다). */
public record AdminAppealItem(Long appealId, Long memberId, String username, MemberStatus memberStatus,
                              String reason, AppealStatus status, LocalDateTime createdAt,
                              LocalDateTime suspendedAt, String suspendReason, Long suspendReportId,
                              String decisionNote, Long decidedBy, LocalDateTime decidedAt) {}
