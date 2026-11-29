package com.example.timetoeat.domain.article.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 댓글 고치기. 길이 규칙은 댓글 쓰기와 같다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UpdateCommentRequest {

    @NotBlank
    @Size(max = 500)
    private String content;

    public UpdateCommentRequest(String content) {
        this.content = content;
    }
}
