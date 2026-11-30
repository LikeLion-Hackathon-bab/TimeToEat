package com.example.timetoeat.domain.post.application.port.out;

import com.example.timetoeat.domain.post.application.port.data.PostData;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;

import java.util.List;

public interface LoadPost {
    Post findById(PostId postId);
    Post findForUpdate(PostId postId);
    List<PostData> findAllPosts();
    /** 모집 중 공고 뒤에 다시 열릴 수 있는 마감 공고(인원이 차서 마감, 확정 전, 만날 시간 전)를 붙인다(빈자리 알림용). */
    default List<PostData> findAllPosts(boolean includeFull) { return findAllPosts(); }
    /** 상태와 관계없이 공고 하나(참여자 포함). 없으면 404 CustomException. */
    PostData findPostData(PostId postId);
    /** status=OPEN 이고 expired_at<=now 인 공고 id, 최대 limit개. */
    List<PostId> findIdsDueForExpiry(java.time.LocalDateTime now, int limit);
}
