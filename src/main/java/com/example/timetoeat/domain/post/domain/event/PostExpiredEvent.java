package com.example.timetoeat.domain.post.domain.event;

import com.example.timetoeat.domain.post.domain.Post;

/**
 * 모집 시간이 끝나 마감된 공고. closedRequests 는 이때 닫은 승인 대기 신청 수(#501).
 * 이 필드 전에 큐에 들어간 메시지는 값이 없어 null 이다(0 으로 본다).
 */
public record PostExpiredEvent(Post post, Integer closedRequests) implements PostEvent{
    public PostExpiredEvent(Post post) {
        this(post, 0);
    }

    public int closedRequestCount() {
        return closedRequests == null ? 0 : closedRequests;
    }

    @Override
    public String getRoutingKey() {
        return "post.event.expired";
    }
}
