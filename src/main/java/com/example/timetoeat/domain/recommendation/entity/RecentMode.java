package com.example.timetoeat.domain.recommendation.entity;

/** 최근 먹은 메뉴 처리. EXCLUDE = 추천에서 뺀다, PENALIZE = 뒤로 보내고 표시한다. */
public enum RecentMode {
    EXCLUDE, PENALIZE
}
