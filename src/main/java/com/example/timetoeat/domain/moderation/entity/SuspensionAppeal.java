package com.example.timetoeat.domain.moderation.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 정지된 회원의 이의 제기. 정지 한 번(suspension_ref)에 하나만 받는다(유일 키).
 * suspension_ref 는 그 정지를 남긴 감사 기록(moderation_action MEMBER_SUSPEND) id, 기록 없이 정지된 경우 0.
 * 스키마: db/suspension_appeal.sql
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "suspension_appeal",
        uniqueConstraints = @UniqueConstraint(name = "uk_suspension_appeal_once", columnNames = {"member_id", "suspension_ref"}),
        indexes = @Index(name = "idx_suspension_appeal_status", columnList = "status, id"))
public class SuspensionAppeal {

    public static final int REASON_MIN = 10;
    public static final int REASON_MAX = 1000;
    public static final int NOTE_MAX = 300;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "suspension_ref", nullable = false)
    private Long suspensionRef;

    @Column(name = "reason", nullable = false, length = REASON_MAX)
    private String reason;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private AppealStatus status;

    /** 처리한 관리자가 회원에게 보여 줄 짧은 답. */
    @Column(name = "decision_note", length = NOTE_MAX)
    private String decisionNote;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    public SuspensionAppeal(Long memberId, Long suspensionRef, String reason, LocalDateTime createdAt) {
        this.memberId = memberId;
        this.suspensionRef = suspensionRef;
        this.reason = reason;
        this.status = AppealStatus.PENDING;
        this.createdAt = createdAt;
    }

    public void decide(boolean accepted, Long adminId, String note, LocalDateTime now) {
        this.status = accepted ? AppealStatus.ACCEPTED : AppealStatus.REJECTED;
        this.decidedBy = adminId;
        this.decisionNote = note;
        this.decidedAt = now;
    }
}
