package com.example.timetoeat.domain.invitation.group;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 그룹 대기실 결과(#399). 그룹마다 하나. 표 모양만 알린다. db/invitation_group.sql */
@Entity
@Table(name = "confirmed_invitation_group_meeting")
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
}
