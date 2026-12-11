package com.example.timetoeat.domain.article.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 같이 먹은 메뉴 목록 전체(최대 5개). 빈 목록이면 모두 뺀다. 같은 코드를 두 번 보내면 한 번으로 본다.
 * revision 은 마지막으로 받은 응답의 revision. 주면 그 사이 다른 곳에서 바꿨을 때 409 를 받는다.
 */
public record MealExtrasRequest(
        @NotNull @Size(max = 5) List<@NotBlank @Size(max = 16) String> codes,
        @PositiveOrZero Integer revision) {
}
