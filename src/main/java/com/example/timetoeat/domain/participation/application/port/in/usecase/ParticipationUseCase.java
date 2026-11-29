package com.example.timetoeat.domain.participation.application.port.in.usecase;

import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;

public interface ParticipationUseCase {
    /** 참여(또는 승인제 공고면 신청). 만료된 공고면 410. 참여·신청이 되면 true. */
    boolean apply(MemberId memberId, PostId postId);

    /** apply 와 같고, 바로 참여(JOINED)인지 신청(PENDING)인지 돌려준다(E2E-12). */
    JoinOutcome join(MemberId memberId, PostId postId);

    enum JoinOutcome { JOINED, PENDING }
}
