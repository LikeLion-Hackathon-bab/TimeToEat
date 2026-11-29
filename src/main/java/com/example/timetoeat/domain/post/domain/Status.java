package com.example.timetoeat.domain.post.domain;

public enum Status {
    OPEN, CLOSED, COMPLETED,
    /** 작성자가 공고를 내림(POST /api/v1/posts/{id}/cancel). 끝난 상태라 다시 열리지 않는다. */
    CANCELED;

    public boolean canApply() {
        return this == OPEN;
    }
}
