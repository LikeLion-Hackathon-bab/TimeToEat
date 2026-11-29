package com.example.timetoeat.domain.post.application.port.in.usecase;

import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;

import java.util.List;

public interface GetPostUseCase {
    /** viewerId: 요청한 회원. 그 회원이 참여한 공고는 joinedByMe가 true다. null이면 모두 false. */
    List<PostRes> getPosts(Long viewerId);

    /** includeFull: 다시 열릴 수 있는 마감 공고도 모집 중 공고 뒤에 붙인다. */
    default List<PostRes> getPosts(Long viewerId, boolean includeFull) { return getPosts(viewerId); }

    /** 회원 정보 없이 조회(joinedByMe는 모두 false). */
    List<PostRes> getPosts();

    /** 공고 하나(마감·만료 포함). 오래된 화면이 409/410을 받은 뒤 사유를 다시 확인할 때 쓴다. */
    PostRes getPost(com.example.timetoeat.domain.post.domain.vo.post.PostId postId, Long viewerId);

    PostRes getPost(com.example.timetoeat.domain.post.domain.vo.post.PostId postId);
}
