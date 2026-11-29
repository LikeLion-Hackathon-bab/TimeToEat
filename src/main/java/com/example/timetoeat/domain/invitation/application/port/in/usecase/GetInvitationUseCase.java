package com.example.timetoeat.domain.invitation.application.port.in.usecase;

import com.example.timetoeat.domain.invitation.adap.in.dto.InvitationListResponse;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;

import java.util.List;

public interface GetInvitationUseCase {
    List<InvitationListResponse> getInvitationList(MemberId inviteeId);

    List<Long> getAcceptedRoomIds(MemberId viewer);

    /** 보낸 초대(#344). 최근 30일, 최근 것부터. */
    List<com.example.timetoeat.domain.invitation.adap.in.dto.SentInvitationResponse> getSentInvitations(MemberId inviterId);

    /** 초대 한 건(#344). 보낸 사람·받은 사람만. */
    com.example.timetoeat.domain.invitation.adap.in.dto.InvitationDetailResponse getInvitation(
            MemberId viewer, com.example.timetoeat.domain.invitation.domain.vo.InvitationId invitationId);
}
