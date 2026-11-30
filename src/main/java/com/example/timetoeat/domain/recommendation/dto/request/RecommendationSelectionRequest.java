package com.example.timetoeat.domain.recommendation.dto.request;

import jakarta.validation.constraints.NotBlank;

public record RecommendationSelectionRequest(@NotBlank String code) {
}
