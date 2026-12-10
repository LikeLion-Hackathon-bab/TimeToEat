package com.example.timetoeat.domain.plans.meeting;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;

import java.time.LocalDateTime;

/**
 * 확정된 약속의 취소 상태(#331). 공고 약속(ConfirmedMeeting)과 초대 약속(ConfirmedInvitationMeeting)이 같은 열과 규칙을 쓴다.
 * 열 기본값이 CONFIRMED라 결과 저장(native insert)은 이 값을 넣지 않아도 된다.
 * ENUM 열은 값을 더할 때마다 ALTER가 필요해 VARCHAR로 둔다(db/meeting_cancel.sql).
 */
@MappedSuperclass
@Getter
public abstract class CancellableMeeting {
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @org.hibernate.annotations.ColumnDefault("'CONFIRMED'")
    @Column(nullable = false, length = 16)
    private MeetingStatus status = MeetingStatus.CONFIRMED;

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Column(name = "cancelled_by")
    private Long cancelledBy;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "cancel_reason", length = 16)
    private MeetingStatus.CancelReason cancelReason;

    public boolean isCancelled() { return status == MeetingStatus.CANCELLED; }

    void cancel(Long by, MeetingStatus.CancelReason reason, LocalDateTime at) {
        this.status = MeetingStatus.CANCELLED;
        this.cancelledBy = by;
        this.cancelReason = reason;
        this.cancelledAt = at;
    }
}
