package com.example.timetoeat.qa;

import com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase;
import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.domain.post.application.port.in.usecase.GetPostUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.*;

/** 공고 응답에 joinedByMe가 없어 Client가 새로고침 뒤 이미 참여한 공고에 '참여하기'를 다시 보였다. */
class PostJoinedByMeIT extends QaIntegrationSupport {
    @Autowired ParticipationUseCase participation;
    @Autowired GetPostUseCase getPostUseCase;

    private PostRes listed(long postId, Long viewerId) {
        return getPostUseCase.getPosts(viewerId).stream()
                .filter(p -> p.postId().equals(postId)).findFirst().orElseThrow();
    }

    @Test
    void onlyTheParticipantSeesJoinedByMe() {
        var owner = member("김민준");
        var joiner = member("최서연");
        var other = member("박지윤");
        var post = openPost(owner, 3);
        participation.apply(new MemberId(joiner.getId()), new PostId(post.getId()));

        assertTrue(listed(post.getId(), joiner.getId()).joinedByMe(), "참여한 회원의 목록 응답");
        assertTrue(getPostUseCase.getPost(new PostId(post.getId()), joiner.getId()).joinedByMe(), "참여한 회원의 단건 응답");
        assertFalse(listed(post.getId(), other.getId()).joinedByMe(), "참여하지 않은 회원");
        assertFalse(listed(post.getId(), owner.getId()).joinedByMe(), "작성자는 참여자가 아니다");
        assertFalse(listed(post.getId(), null).joinedByMe(), "회원을 모르면 false");
    }
}
