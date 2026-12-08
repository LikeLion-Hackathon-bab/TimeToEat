package com.example.timetoeat.domain.invitation.application.service;

import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitation;
import com.example.timetoeat.domain.invitation.exception.InvitationErrorCode;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.error.exception.CustomException;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 초대를 보내기 전 보낸 사람 → 받는 사람 한 쌍을 확인한다. 1:1 초대와 그룹 초대가 같이 쓴다(#574).
 * 쌍(또는 회원) 잠금을 잡은 뒤에 부른다. 잠금 전 일반 조회는 옛 스냅숏을 봐서 동시 초대를 못 막는다.
 */
public final class InvitationSendLimit {

    /** 같은 친구에게 {@link #WINDOW} 안에 보낼 수 있는 초대 수. 취소·만료된 것도 센다(보안 재검토, 알림 반복 막기). */
    public static final int PER_FRIEND = 5;
    public static final Duration WINDOW = Duration.ofHours(24);

    private InvitationSendLimit() {
    }

    /**
     * 1) 마감이 지났는데 아직 정리되지 않은 대기 초대를 만료로 바꾼다. 그래야 같은 친구에게 다시 보낼 수 있다(#344).
     * 2) 대기 중 초대가 있으면 409 INVITATION_ALREADY_PENDING.
     * 3) 취소하고 다시 보내기를 되풀이하면 받는 사람에게 알림이 계속 간다. 같은 친구에게 24시간에 5번 넘으면 429 INVITATION_TOO_MANY.
     */
    public static void check(LoadInvitation load, MemberId inviter, MemberId invitee, LocalDateTime now) {
        load.expireDuePair(inviter, invitee, now);
        if (load.existsPending(inviter, invitee)) {
            throw new CustomException(InvitationErrorCode.ALREADY_PENDING);
        }
        if (load.countSentSince(inviter, invitee, now.minus(WINDOW)) >= PER_FRIEND) {
            throw new CustomException(InvitationErrorCode.TOO_MANY);
        }
    }
}
