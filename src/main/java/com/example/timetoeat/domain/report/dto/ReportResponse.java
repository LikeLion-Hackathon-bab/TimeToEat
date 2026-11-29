package com.example.timetoeat.domain.report.dto;

import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;

import java.time.LocalDateTime;

/** 신고한 사람이 보는 신고 한 건. 관리자 메모와 처리한 관리자는 보여 주지 않는다. */
public record ReportResponse(Long reportId, ReportTargetType targetType, Long targetId, ReportReason reason,
                             ReportStatus status, LocalDateTime createdAt, LocalDateTime resolvedAt) {
    public static ReportResponse from(Report r) {
        return new ReportResponse(r.getId(), r.getTargetType(), r.getTargetId(), r.getReason(), r.getStatus(),
                r.getCreatedAt(), r.getResolvedAt());
    }
}
