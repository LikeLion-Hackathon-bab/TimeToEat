package com.example.timetoeat.domain.invitation.group;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 어느 초대가 어느 그룹인지(#399). 표 모양만 알린다. db/invitation_group.sql */
@Entity
@Table(name = "invitation_group_member",
        indexes = @Index(name = "idx_invitation_group_member_group", columnList = "group_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class InvitationGroupMemberEntity {
    @Id
    @Column(name = "invitation_id")
    private Long invitationId;

    @Column(name = "group_id", nullable = false)
    private Long groupId;
}
