package com.example.timetoeat.domain.report.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 신고 한 건. 한 회원은 같은 대상을 한 번만 신고한다(uk_report_reporter_target).
 * 신고만으로 대상에게 아무 조치도 하지 않는다. 관리자가 보고 기각하거나 조치한다.
 * enum 열은 VARCHAR로 둔다(MySQL ENUM은 값을 더할 때마다 ALTER가 필요했다). 스키마: db/report_block.sql
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "report",
        uniqueConstraints = @UniqueConstraint(name = "uk_report_reporter_target",
                columnNames = {"reporter_id", "target_type", "target_id"}),
        indexes = {
                @Index(name = "idx_report_status_created", columnList = "status, created_at"),
                @Index(name = "idx_report_target_member", columnList = "target_member_id"),
                @Index(name = "idx_report_target", columnList = "target_type, target_id, status")
        })
public class Report extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reporter_id", nullable = false)
    private Long reporterId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "target_type", nullable = false, length = 20)
    private ReportTargetType targetType;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    /** 대상 글·댓글·공고를 쓴 회원(회원 신고면 그 회원). 관리자가 정지할 때 쓴다. */
    @Column(name = "target_member_id", nullable = false)
    private Long targetMemberId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "reason", nullable = false, length = 20)
    private ReportReason reason;

    @Column(name = "detail", length = 500)
    private String detail;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private ReportStatus status;

    @Column(name = "resolved_by_id")
    private Long resolvedById;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    /** 관리자 메모. 신고자에게는 보여 주지 않는다. */
    @Column(name = "resolution_note", length = 500)
    private String resolutionNote;

    /** 두 관리자가 동시에 처리하면 늦은 쪽이 충돌(409)한다. */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    public Report(Long reporterId, ReportTargetType targetType, Long targetId, Long targetMemberId,
                  ReportReason reason, String detail) {
        this.reporterId = reporterId;
        this.targetType = targetType;
        this.targetId = targetId;
        this.targetMemberId = targetMemberId;
        this.reason = reason;
        this.detail = detail;
        this.status = ReportStatus.RECEIVED;
    }

    public boolean isOpen() { return status == ReportStatus.RECEIVED; }

    /** 관리자 처리. 이미 처리된 신고는 다시 처리하지 않는다(호출하는 쪽이 isOpen으로 먼저 확인). */
    public void resolve(ReportStatus result, Long adminId, String note, LocalDateTime now) {
        if (result == ReportStatus.RECEIVED) throw new IllegalArgumentException("처리 결과가 아닙니다");
        this.status = result;
        this.resolvedById = adminId;
        this.resolutionNote = note;
        this.resolvedAt = now;
    }
}
