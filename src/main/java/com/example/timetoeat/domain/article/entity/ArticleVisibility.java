package com.example.timetoeat.domain.article.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

/**
 * 식사 인증 글 공개 범위. FRIENDS = 친구 공개(기본), PRIVATE = 나만 보기.
 * 홈 피드와 글 상세가 친구 기준이라 모르는 사람에게 보이는 '전체 공개'는 두지 않는다.
 */
public enum ArticleVisibility {
    FRIENDS, PRIVATE;

    @JsonCreator
    public static ArticleVisibility from(Object v) {
        if (v == null) return null;
        return ArticleVisibility.valueOf(v.toString().trim().toUpperCase(Locale.ROOT));
    }
}
