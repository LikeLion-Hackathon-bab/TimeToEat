package com.example.timetoeat.domain.plans.meeting;

import jakarta.persistence.*;
import lombok.Getter;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;

@Entity
@Getter
public class ConfirmedMeeting {
    @Id private Long postId;
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "post_id", insertable = false, updatable = false)
    private PostEntity post;
    @Column(nullable = false) private String restaurant;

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
