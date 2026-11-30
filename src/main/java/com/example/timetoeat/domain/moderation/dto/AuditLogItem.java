package com.example.timetoeat.domain.moderation.dto;

import com.example.timetoeat.domain.moderation.entity.ModerationAction;
import com.example.timetoeat.domain.moderation.entity.ModerationActionType;
import com.example.timetoeat.domain.report.entity.ReportTargetType;

import java.time.LocalDateTime;

public record AuditLogItem(Long id, Long adminId, ModerationActionType action, ReportTargetType targetType, Long targetId,
                           Long reportId, String beforeState, String afterState, String reason, LocalDateTime createdAt) {
    public static AuditLogItem from(ModerationAction a) {
        return new AuditLogItem(a.getId(), a.getAdminId(), a.getAction(), a.getTargetType(), a.getTargetId(),
                a.getReportId(), a.getBeforeState(), a.getAfterState(), a.getReason(), a.getCreatedAt());
    }
}
