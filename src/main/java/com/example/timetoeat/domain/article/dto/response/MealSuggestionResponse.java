package com.example.timetoeat.domain.article.dto.response;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.entity.MealAnalysisStatus;
import com.example.timetoeat.domain.article.entity.MealSuggestionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 내 글의 사진 인식 후보. current 는 글쓴이의 지금 식사 기록이고 없으면 null 로 내보낸다.
 * analysis 는 인식 작업 상태, revision 은 글쓴이가 바꾼 횟수(PUT 에 다시 주면 충돌을 알 수 있다).
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record MealSuggestionResponse(MealSuggestionStatus status, MealAnalysisStatus analysis, int revision,
                                     Current current, List<FoodCandidate> candidates) {

    public record Current(String code, String label) {
    }
}
