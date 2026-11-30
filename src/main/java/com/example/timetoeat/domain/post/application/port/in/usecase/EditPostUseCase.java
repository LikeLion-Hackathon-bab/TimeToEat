package com.example.timetoeat.domain.post.application.port.in.usecase;

import com.example.timetoeat.domain.post.application.port.in.command.UpdatePostCommand;
import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;

/** 작성자의 공고 수정·취소(E2E-11). */
public interface EditPostUseCase {
    /** 모집 중인 공고를 고친다. 결과 공고를 돌려준다. */
    PostRes update(MemberId memberId, PostId postId, UpdatePostCommand command);

    /** 확정 전 공고를 내린다(CANCELED). 이미 취소됐으면 그대로 둔다(다시 보내도 같은 결과). */
    PostRes cancel(MemberId memberId, PostId postId);
}
