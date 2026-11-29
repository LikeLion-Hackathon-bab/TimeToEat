package com.example.timetoeat.domain.article.dto.response;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.entity.MealSuggestionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 내 글의 사진 인식 후보. current 는 글쓴이의 지금 식사 기록이고 없으면 null 로 내보낸다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record MealSuggestionResponse(MealSuggestionStatus status, Current current, List<FoodCandidate> candidates) {

    public record Current(String code, String label) {
    }
}
