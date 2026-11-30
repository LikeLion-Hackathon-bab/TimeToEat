package com.example.timetoeat.domain.article.dto.request;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 고른 메뉴 코드(후보나 메뉴 목록). null 이면 "다 아니에요".
 * revision 은 마지막으로 받은 응답의 revision. 주면 그 사이 다른 곳에서 바꿨을 때 409 를 받는다. 없으면 검사하지 않는다.
 */
public record MealSuggestionChooseRequest(@Size(max = 16) String code, @PositiveOrZero Integer revision) {
}
