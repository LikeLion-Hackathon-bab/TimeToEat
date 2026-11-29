package com.example.timetoeat.domain.article.dto.ai;

/** food-ai /v1/infer 의 candidates[] 한 칸. 식별불가(00000000)는 담지 않는다. */
public record FoodCandidate(String code, String label, double confidence) {
}
