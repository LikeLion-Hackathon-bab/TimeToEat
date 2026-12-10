package com.example.timetoeat.domain.invitation.group;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 그룹 대기실 결과(#399). 그룹마다 하나. 표 모양만 알린다. db/invitation_group.sql */
@Entity
@Table(name = "confirmed_invitation_group_meeting", // 약속 리마인더가 1분마다 status, meeting_at 으로 찾는다(db/meeting_time_index.sql)
        indexes = @Index(name = "idx_cigm_status_meeting_at", columnList = "status, meeting_at"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class ConfirmedInvitationGroupMeeting {
    @Id
    @Column(name = "group_id")
    private Long groupId;

    @Column(name = "meeting_at", nullable = false)
    private LocalDateTime meetingAt;

    @Column(nullable = false)
    private String location;

    @Column(nullable = false)
    private String restaurant;

    // 취소 상태(#441). 결과 저장은 native insert 라 열 기본값 CONFIRMED 를 쓴다. db/invitation_group_meeting_cancel.sql
    @org.hibernate.annotations.ColumnDefault("'CONFIRMED'")
    @Column(nullable = false, length = 16)
    private String status = "CONFIRMED";

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Column(name = "cancelled_by")
    private Long cancelledBy;

    @Column(name = "cancel_reason", length = 16)
    private String cancelReason;
}
