package com.example.timetoeat.domain.participation.request;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 승인제 공고의 참가 신청(E2E-12). 한 회원은 한 공고에 신청 행 하나만 가진다(거절된 뒤 다시 신청 못 함).
 * 기존 DB 는 db/seat_alert_approval.sql 로 표를 만든다.
 */
@Entity
@Table(name = "participation_request",
        uniqueConstraints = @UniqueConstraint(name = "uk_participation_request_post_member", columnNames = {"post_id", "member_id"}),
        indexes = @Index(name = "idx_participation_request_post_status", columnList = "post_id, status"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class JoinRequestEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "post_id", nullable = false)
    private PostEntity post;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private JoinRequestStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    public JoinRequestEntity(PostEntity post, MemberEntity member, LocalDateTime now) {
        this.post = post;
        this.member = member;
        this.status = JoinRequestStatus.PENDING;
        this.createdAt = now;
    }

    public void decide(JoinRequestStatus result, LocalDateTime now) {
        this.status = result;
        this.decidedAt = now;
    }
}
