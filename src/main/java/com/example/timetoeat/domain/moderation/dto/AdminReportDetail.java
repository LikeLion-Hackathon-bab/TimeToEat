package com.example.timetoeat.domain.moderation.dto;

import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 관리자 신고 상세. 신고자는 id만 보여 준다(최소 정보). target: 대상 미리보기(없어졌으면 exists=false).
 * history: 같은 대상에 대한 지난 조치(최신부터).
 */
public record AdminReportDetail(Long reportId, Long reporterId, ReportTargetType targetType, Long targetId,
                                ReportReason reason, String detail, ReportStatus status, Long version,
                                String resolutionNote, Long resolvedById, LocalDateTime createdAt, LocalDateTime resolvedAt,
                                long sameTargetCount, TargetPreview target, Member targetMember,
                                List<AuditLogItem> history) {

    /** text: 글은 사진 주소, 댓글은 내용, 공고는 메시지. hidden: 글·댓글이 숨겨졌는지. */
    public record TargetPreview(boolean exists, String text, String imageUrl, Boolean hidden, Long articleId) {}

    public record Member(Long memberId, String username, String status, String role) {}
}
