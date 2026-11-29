package com.example.timetoeat.domain.invitation.application.port.in.usecase;

import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;

public interface InvitationUseCase {
    void sendInvitation(MemberId inviterId, SendInvitationCommand command);
    String acceptInvitation(MemberId inviterId, InvitationId invitedId);
    void rejectInvitation(MemberId inviterId, InvitationId invitedId);

    /** 대기 중 초대를 보낸 사람이 취소하거나, 수락된 초대의 대기실에서 나간다(#344, F46). */
    void cancelInvitation(MemberId viewer, InvitationId invitationId);
}
