package com.example.timetoeat.domain.plans.meeting;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 약속 참석 확인(#345). 한 사람이 한 약속에 한 줄. 본인만 남기고, 확인 기간 안에서는 바꿀 수 있다.
 * kind: ANNOUNCEMENT(공고 밥약, meeting_id = post_id) | INVITATION(초대 밥약, meeting_id = invitation_id).
 * 줄이 없으면 '확인 안 함'이다. 노쇼로 따로 적지 않는다.
 */
@Entity
@Table(name = "meeting_attendance",
        uniqueConstraints = @UniqueConstraint(name = "uk_meeting_attendance", columnNames = {"kind", "meeting_id", "member_id"}),
        indexes = @Index(name = "idx_meeting_attendance_member", columnList = "member_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MeetingAttendance {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 16)
    private String kind;

    @Column(name = "meeting_id", nullable = false)
    private Long meetingId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    /** true: 참석함, false: 못 갔어요. */
    @Column(nullable = false)
    private boolean attended;

    /** 마지막으로 남긴 시각(Asia/Seoul 벽시계). */
    @Column(name = "responded_at", nullable = false)
    private LocalDateTime respondedAt;
}
