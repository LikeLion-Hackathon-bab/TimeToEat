package com.example.timetoeat.domain.recommendation.dto.request;

import com.example.timetoeat.domain.recommendation.entity.FeedbackType;
import jakarta.validation.constraints.NotNull;

/** NOT_INTERESTED 는 추천 목록 안 code 필수, GOOD·BAD 는 code 를 쓰지 않는다. */
public record RecommendationFeedbackRequest(@NotNull FeedbackType type, String code) {
}
