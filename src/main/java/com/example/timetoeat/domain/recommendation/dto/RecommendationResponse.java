package com.example.timetoeat.domain.recommendation.dto;

import com.example.timetoeat.domain.recommendation.entity.RecentMode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * GET /api/v1/recommendations/me. cached = 앞서 같은 조건으로 받은 결과를 다시 준 것.
 * personalized·tasteApplied·allergyFiltered 는 추천했을 때의 값이다(뜻은 MenuRecommendationResponse).
 * degraded = 추천 서버가 실패해 메뉴 표 후보로 대신 추천했다(#516). 이 결과는 캐시로 다시 주지 않는다.
 * exhausted = 다시 추천했지만 바로 앞 추천(30분 안)과 메뉴·순서가 같아 더 보여 줄 메뉴가 없다(#526).
 * 이때는 새 기록을 만들지 않고 앞 추천(같은 recommendationId)을 준다.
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
        boolean allergyFiltered,
        boolean degraded,
        boolean exhausted
) {
    public RecommendationResponse asCached() {
        return cached ? this : new RecommendationResponse(recommendationId, recentMode, true, createdAt, items, excludedCodes,
                personalized, tasteApplied, allergyFiltered, degraded, exhausted);
    }
}
