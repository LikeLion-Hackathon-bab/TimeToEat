package com.example.timetoeat.domain.invitation.group;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 그룹 초대 묶음(#399). 표 모양을 Hibernate 에 알리는 용도다(ddl-auto=validate, 시험의 create).
 * 읽고 쓰기는 {@link GroupInvitationStore} 가 SQL 로 한다(행 잠금 순서를 직접 정하려고).
 * db/invitation_group.sql
 */
@Entity
@Table(name = "invitation_group",
        uniqueConstraints = @UniqueConstraint(name = "uk_invitation_group_idem", columnNames = {"inviter_id", "idempotency_key"}),
        indexes = @Index(name = "idx_invitation_group_status_expires", columnList = "status, expires_at"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class InvitationGroupEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "inviter_id", nullable = false)
    private Long inviterId;

    private String message;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "close_reason", length = 20)
    private String closeReason;

    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;
}
