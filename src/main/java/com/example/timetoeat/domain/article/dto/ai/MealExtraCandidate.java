package com.example.timetoeat.domain.article.dto.ai;

import com.example.timetoeat.domain.article.entity.MealExtraKind;

/**
 * 같이 먹었을 수 있는 메뉴 후보(사진 인식 items 중 대표와 다른 코드). meal_suggestion.extra_candidates_json 에 담는다.
 * kind 는 저장할 때 서버가 메뉴 표(menu-profile m)로 정한다.
 */
public record MealExtraCandidate(String code, String label, double confidence, MealExtraKind kind) {
}
