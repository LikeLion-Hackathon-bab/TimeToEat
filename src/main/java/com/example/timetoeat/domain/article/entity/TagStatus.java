package com.example.timetoeat.domain.article.entity;

/** 글 태그 상태. */
public enum TagStatus {
    /** 태그된 사람이 아직 답하지 않음. 식사 기록·밥 상태·사진 목록에 넣지 않는다. */
    PENDING,
    /** 태그된 사람이 수락함. 함께 먹은 식사로 센다. */
    ACCEPTED,
    /** 태그된 사람이 대기 중에 거절함. */
    DECLINED,
    /** 태그된 사람이 수락한 뒤 스스로 풀었음. */
    REMOVED,
    /** 글쓴이가 태그를 뺌. */
    WITHDRAWN;

    public boolean isClosed() {
        return this == DECLINED || this == REMOVED || this == WITHDRAWN;
    }
}
