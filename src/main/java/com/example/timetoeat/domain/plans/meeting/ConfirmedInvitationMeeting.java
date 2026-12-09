package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 개별 초대 방의 확정 결과. 초대당 1건(invitation_id PK). meetingAt은 Asia/Seoul 벽시계. */
@Entity
@Table(name = "confirmed_invitation_meeting", // 약속 리마인더가 1분마다 status, meeting_at 으로 찾는다(db/meeting_time_index.sql)
        indexes = @Index(name = "idx_cim_status_meeting_at", columnList = "status, meeting_at"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConfirmedInvitationMeeting {
    @Id
    @Column(name = "invitation_id")
    private Long invitationId;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invitation_id", insertable = false, updatable = false)
    private InvitationEntity invitation;

    @Column(name = "meeting_at", nullable = false)
    private LocalDateTime meetingAt;

    @Column(nullable = false)
    private String location;

    @Column(nullable = false)
    private String restaurant;

    // 취소 상태(#331). 열 기본값이 CONFIRMED라 결과 저장(native insert)은 이 값을 넣지 않아도 된다.
    // ENUM 열은 값을 더할 때마다 ALTER가 필요해 VARCHAR로 둔다(db/meeting_cancel.sql).
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @org.hibernate.annotations.ColumnDefault("'CONFIRMED'")
    @Column(nullable = false, length = 16)
    private MeetingStatus status = MeetingStatus.CONFIRMED;

    @Column(name = "cancelled_at")
    private java.time.LocalDateTime cancelledAt;

    @Column(name = "cancelled_by")
    private Long cancelledBy;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "cancel_reason", length = 16)
    private MeetingStatus.CancelReason cancelReason;

    public boolean isCancelled() { return status == MeetingStatus.CANCELLED; }

    void cancel(Long by, MeetingStatus.CancelReason reason, java.time.LocalDateTime at) {
        this.status = MeetingStatus.CANCELLED;
        this.cancelledBy = by;
        this.cancelReason = reason;
        this.cancelledAt = at;
    }
}
