package com.example.timetoeat.domain.recommendation.dto;

import com.example.timetoeat.domain.recommendation.entity.RecentMode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * GET /api/v1/recommendations/me. cached = 앞서 같은 조건으로 받은 결과를 다시 준 것.
 * personalized·tasteApplied·allergyFiltered 는 추천했을 때의 값이다(뜻은 MenuRecommendationResponse).
 */
public record RecommendationResponse(
        Long recommendationId,
        RecentMode recentMode,
        boolean cached,
        LocalDateTime createdAt,
        List<MenuRecommendationResponse.Item> items,
        List<String> excludedCodes,
        boolean personalized,
        boolean tasteApplied,
        boolean allergyFiltered
) {
    public RecommendationResponse asCached() {
        return cached ? this : new RecommendationResponse(recommendationId, recentMode, true, createdAt, items, excludedCodes,
                personalized, tasteApplied, allergyFiltered);
    }
}
