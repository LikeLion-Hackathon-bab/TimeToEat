package com.example.timetoeat.domain.post.adap.out.persistence;

import org.hibernate.annotations.ColumnDefault;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "post", indexes = {
        @Index(name = "idx_post_status_expired_at", columnList = "status, expired_at"), // 모집 중 목록·만료 처리(db/post_status_expired_index.sql)
        // 약속 리마인더(만날 시각 범위)와 다시 열릴 수 있는 마감 공고(만날 시각 전)(db/meeting_time_index.sql)
        @Index(name = "idx_post_meeting_at", columnList = "meeting_at")})
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(onConstructor_ = @Default)
@Getter
public class PostEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target_count", nullable = false)
    private int targetCount;

    // VARCHAR: MySQL ENUM 이면 값을 더할 때마다 ALTER 가 필요하다(db/post_edit_cancel.sql)
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "meeting_at", nullable = false)
    private LocalDateTime meetingAt;

    @Column(name = "expired_at", nullable = false)
    private LocalDateTime expiredAt;

    @Column(nullable = false)
    private String location;

    @Column(nullable = false, length = 100)
    private String message;

    /** 마감 사유(CloseReason). OPEN이면 null. 기존 DB는 db/post_close_reason.sql 로 컬럼을 더한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason")
    private com.example.timetoeat.domain.post.domain.CloseReason closeReason;

    /** 공고 내용 버전(수정·취소마다 +1). db/post_edit_cancel.sql */
    @Column(nullable = false)
    private long version;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    /**
     * 승인제 공고(E2E-12). true면 참여가 '신청 → 작성자 승인'이고 신청은 인원에 들어가지 않는다.
     * 작성할 때만 정하고 바꾸지 않는다. 기존 DB는 db/seat_alert_approval.sql 로 열을 더한다(기존 공고는 false).
     */
    // 운영 DB(db/seat_alert_approval.sql)와 같게 기본값 0을 둔다. 열을 모르는 INSERT도 바로 참여 공고가 된다
    @ColumnDefault("0")
    @Column(name = "approval_required", nullable = false)
    private boolean approvalRequired;

    /** version 열 전의 생성자(시험 코드가 씀). 새 공고는 version 0. */
    public PostEntity(Long id, int targetCount, Status status, LocalDateTime createdAt, LocalDateTime meetingAt,
                      LocalDateTime expiredAt, String location, String message,
                      com.example.timetoeat.domain.post.domain.CloseReason closeReason, MemberEntity member) {
        this(id, targetCount, status, createdAt, meetingAt, expiredAt, location, message, closeReason, 0L, member, false);
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public void setCloseReason(com.example.timetoeat.domain.post.domain.CloseReason closeReason) {
        this.closeReason = closeReason;
    }

    public void setExpiredAt(LocalDateTime expiredAt) {
        this.expiredAt = expiredAt;
    }

    // 공고 수정(PostEditService). PostMapper.updateEntityFromDomain 이 setter 로 옮긴다.
    public void setTargetCount(int targetCount) {
        this.targetCount = targetCount;
    }

    public void setMeetingAt(LocalDateTime meetingAt) {
        this.meetingAt = meetingAt;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    /** 승인제로 만든다(작성 직후에만 부른다). */
    public void requireApproval() {
        this.approvalRequired = true;
    }

    public void setVersion(long version) {
        this.version = version;
    }
}
