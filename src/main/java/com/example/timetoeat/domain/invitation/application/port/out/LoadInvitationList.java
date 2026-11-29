package com.example.timetoeat.domain.invitation.application.port.out;

import com.example.timetoeat.domain.invitation.adap.in.data.InvitationListData;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;

import java.util.List;

public interface LoadInvitationList {
    /** 받은 초대 중 대기 중이고 마감 전인 것. */
    List<InvitationListData> findInvitationListById(MemberId inviteeId, java.time.LocalDateTime now);

    /** 보낸 초대(#344). since 뒤에 보낸 것, 최근 것부터 limit 건. */
    List<com.example.timetoeat.domain.invitation.adap.in.data.SentInvitationData> findSent(
            MemberId inviterId, java.time.LocalDateTime since, int limit);

    /** 초대 한 건과 두 회원 정보(#344). */
    java.util.Optional<com.example.timetoeat.domain.invitation.adap.in.data.InvitationDetailData> findDetail(
            com.example.timetoeat.domain.invitation.domain.vo.InvitationId invitationId);

    List<Long> getAcceptedRoomIds(MemberId viewer);
}
