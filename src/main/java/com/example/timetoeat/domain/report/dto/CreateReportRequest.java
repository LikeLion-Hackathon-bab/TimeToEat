package com.example.timetoeat.domain.report.dto;

import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateReportRequest(
        @NotNull(message = "신고할 대상을 골라 주세요.") ReportTargetType targetType,
        @NotNull(message = "신고할 대상을 골라 주세요.") @Positive(message = "신고할 대상을 골라 주세요.") Long targetId,
        @NotNull(message = "신고 사유를 골라 주세요.") ReportReason reason,
        @Size(max = 500, message = "내용은 500자까지 쓸 수 있습니다.") String detail
) {}
