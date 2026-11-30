package com.example.timetoeat.domain.article.dto.request;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 고른 메뉴 코드(후보나 메뉴 목록), 또는 목록에 없어 직접 적은 이름(customName). 둘 다 null 이면 "다 아니에요".
 * 둘을 함께 보내면 400. 직접 적은 이름은 서버가 다듬어 20자 안이어야 한다(#454).
 * revision 은 마지막으로 받은 응답의 revision. 주면 그 사이 다른 곳에서 바꿨을 때 409 를 받는다. 없으면 검사하지 않는다.
 */
public record MealSuggestionChooseRequest(
        @Size(max = 16) String code,
        @Size(max = 60) String customName,
        @PositiveOrZero Integer revision) {
}
