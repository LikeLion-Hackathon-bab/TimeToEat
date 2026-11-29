package com.example.timetoeat.domain.article.dto.request;

import jakarta.validation.constraints.Size;

/** 고른 후보 코드. null 이면 "다 아니에요". */
public record MealSuggestionChooseRequest(@Size(max = 16) String code) {
}
