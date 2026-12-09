package com.example.timetoeat.domain.invitation.adap.out.persistence;

import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
// 1분마다 도는 만료 정리용 색인. 운영 DB 에는 db/invitation_expiry.sql 이 만든다. 시험 DB(ddl create)도 같은 모양이 되게 적는다.
// 대기 중 쌍 유일 키(uk_invitation_pending_pair)는 식 인덱스라 여기 적을 수 없다(db/invitation_pending_unique.sql).
@Table(name = "invitation", indexes = @Index(name = "idx_invitation_status_expires", columnList = "status, expires_at"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(onConstructor_ = @Default)
@Getter
public class InvitationEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inviter_id", nullable = false)
    private MemberEntity inviter;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invitee_id", nullable = false)
    private MemberEntity invitee;

    private String message;

    // VARCHAR: MySQL ENUM 이면 상태를 더할 때마다 ALTER 가 필요하다(db/invitation_expiry.sql)
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(length = 20)
    private InvitationStatus status;

    private LocalDateTime createdAt;

    /**
     * 응답 마감. 이 시각이 지나면 수락·거절할 수 없다(#344). db/invitation_expiry.sql
     * 앱은 늘 값을 넣는다. DB 기본값은 이 열을 모르는 쪽(이전 버전 앱으로 되돌렸을 때, SQL 로 직접 넣는 시험)을 위한 것이다.
     */
    @Column(name = "expires_at", nullable = false)
    @org.hibernate.annotations.ColumnDefault("(CURRENT_TIMESTAMP(6) + INTERVAL 24 HOUR)")
    private LocalDateTime expiresAt;

    /** 마감 열 전의 생성자(시험 코드가 씀). 마감은 만든 시각 + 기본 응답 시간. */
    public InvitationEntity(Long id, MemberEntity inviter, MemberEntity invitee, String message,
                            InvitationStatus status, LocalDateTime createdAt) {
        this(id, inviter, invitee, message, status, createdAt,
                createdAt == null ? null : createdAt.plus(com.example.timetoeat.domain.invitation.domain.Invitation.DEFAULT_RESPONSE_TIME));
    }
}
