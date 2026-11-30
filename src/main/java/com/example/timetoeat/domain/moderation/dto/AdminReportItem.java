package com.example.timetoeat.domain.moderation.dto;

import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;

import java.time.LocalDateTime;

/** 관리자 신고 목록 한 줄. sameTargetCount: 같은 대상에 들어온 신고 수(대기 중 포함 전체). */
public record AdminReportItem(Long reportId, ReportTargetType targetType, Long targetId, Long targetMemberId,
                              String targetMemberName, ReportReason reason, String detail, ReportStatus status,
                              long sameTargetCount, Long version, LocalDateTime createdAt, LocalDateTime resolvedAt) {}
