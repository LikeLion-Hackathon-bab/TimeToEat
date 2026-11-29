package com.example.timetoeat.domain.recommendation.dto;

import com.example.timetoeat.domain.recommendation.entity.FeedbackType;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;

import java.time.LocalDateTime;
import java.util.List;

/** 추천 상세(본인 것만). selected·rating 은 없으면 null. cached 는 항상 false. 근거 표시 값은 RecommendationResponse 와 같다. */
public record RecommendationDetailResponse(
        Long recommendationId,
        RecentMode recentMode,
        boolean cached,
        LocalDateTime createdAt,
        List<MenuRecommendationResponse.Item> items,
        List<String> excludedCodes,
        Selected selected,
        Feedback feedback,
        boolean personalized,
        boolean tasteApplied,
        boolean allergyFiltered
) {
    public record Selected(String code, String label, LocalDateTime selectedAt) {
    }

    public record Feedback(List<String> notInterested, FeedbackType rating) {
    }
}
