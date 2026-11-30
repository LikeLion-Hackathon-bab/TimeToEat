package com.example.timetoeat.domain.invitation.application.port.out;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;

public interface SaveInvitation {
    Invitation save(Invitation invitation);

    /** 대기 중이고 마감 전인 초대를 보낸 사람이 취소한다(#344). 바뀌었으면 true. */
    boolean cancelPending(com.example.timetoeat.domain.invitation.domain.vo.InvitationId invitationId,
                          MemberId inviterId, java.time.LocalDateTime now);
}
