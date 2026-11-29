package com.example.timetoeat.domain.recommendation.dto;

import com.example.timetoeat.domain.recommendation.entity.RecentMode;

import java.time.LocalDateTime;
import java.util.List;

/** GET /api/v1/recommendations/me. cached = 앞서 같은 조건으로 받은 결과를 다시 준 것. */
public record RecommendationResponse(
        Long recommendationId,
        RecentMode recentMode,
        boolean cached,
        LocalDateTime createdAt,
        List<MenuRecommendationResponse.Item> items,
        List<String> excludedCodes
) {
    public RecommendationResponse asCached() {
        return cached ? this : new RecommendationResponse(recommendationId, recentMode, true, createdAt, items, excludedCodes);
    }
}
