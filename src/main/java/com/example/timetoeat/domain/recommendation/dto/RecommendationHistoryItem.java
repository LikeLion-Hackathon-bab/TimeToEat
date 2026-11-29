package com.example.timetoeat.domain.recommendation.dto;

import com.example.timetoeat.domain.recommendation.entity.FeedbackType;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;

import java.time.LocalDateTime;

/** 추천 이력 한 줄. topLabel = 첫 번째 메뉴(빈 추천이면 null). */
public record RecommendationHistoryItem(
        Long recommendationId,
        LocalDateTime createdAt,
        RecentMode recentMode,
        String topLabel,
        int itemCount,
        SelectedMenu selected,
        FeedbackType rating
) {
    public record SelectedMenu(String code, String label) {
    }
}
