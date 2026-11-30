package com.example.timetoeat.domain.article.dto.request;

import com.example.timetoeat.domain.article.entity.ArticleVisibility;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 글 공개 범위 바꾸기. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChangeVisibilityRequest {

    @NotNull
    private ArticleVisibility visibility;

    public ChangeVisibilityRequest(ArticleVisibility visibility) {
        this.visibility = visibility;
    }
}
