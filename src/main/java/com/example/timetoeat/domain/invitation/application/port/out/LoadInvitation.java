package com.example.timetoeat.domain.invitation.application.port.out;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;

import java.util.Optional;

public interface LoadInvitation {
    Optional<Invitation> findById(InvitationId invitationId);

    /**
     * 초대 행을 FOR UPDATE 로 읽는다(트랜잭션 끝까지 잠금, #344 취소).
     * 일반 조회를 먼저 하면 MySQL 스냅숏이 잠금 전에 잡혀, 그 뒤 확정 결과 확인이 옛 상태를 본다.
     */
    Optional<Invitation> findForUpdate(InvitationId invitationId);

    /**
     * 두 회원 행을 id 오름차순으로 FOR UPDATE 잠근다(트랜잭션 끝까지).
     * 같은 쌍의 초대 전송을 직렬화하고, 순서가 고정이라 A→B·B→A 동시 전송도 교착되지 않는다.
     */
    void lockPair(MemberId first, MemberId second);

    boolean existsPending(MemberId inviterId, MemberId inviteeId);

    /** 같은 보낸이→받는이의 마감 지난 대기 초대를 EXPIRED 로 바꾼다(#344). 다시 초대하기 전에 부른다. */
    int expireDuePair(MemberId inviterId, MemberId inviteeId, java.time.LocalDateTime now);

    /** 같은 보낸이→받는이로 since 뒤에 만든 초대 수. */
    long countSentSince(MemberId inviterId, MemberId inviteeId, java.time.LocalDateTime since);
}
