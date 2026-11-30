package com.example.timetoeat.domain.moderation.entity;

import com.example.timetoeat.domain.report.entity.ReportTargetType;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 관리자 조치 감사 기록 한 줄. 누가(admin_id), 무엇을(action, 대상), 전·후 상태, 사유를 남긴다.
 * 고치거나 지우지 않는다(추가만). 스키마: db/moderation.sql
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "moderation_action", indexes = {
        @Index(name = "idx_moderation_action_target", columnList = "target_type, target_id"),
        @Index(name = "idx_moderation_action_created", columnList = "created_at")
})
public class ModerationAction {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_id", nullable = false)
    private Long adminId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "action", nullable = false, length = 30)
    private ModerationActionType action;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "target_type", nullable = false, length = 20)
    private ReportTargetType targetType;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    /** 신고를 처리하며 한 조치면 그 신고 id. 직접 조치면 NULL. */
    @Column(name = "report_id")
    private Long reportId;

    @Column(name = "before_state", length = 30)
    private String beforeState;

    @Column(name = "after_state", length = 30)
    private String afterState;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public ModerationAction(Long adminId, ModerationActionType action, ReportTargetType targetType, Long targetId,
                            Long reportId, String beforeState, String afterState, String reason, LocalDateTime createdAt) {
        this.adminId = adminId;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.reportId = reportId;
        this.beforeState = beforeState;
        this.afterState = afterState;
        this.reason = reason;
        this.createdAt = createdAt;
    }
}
