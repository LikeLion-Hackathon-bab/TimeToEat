package com.example.timetoeat.infra.ai.retry;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class AiInferRequestMessage {

    private Long articleId;
    private Long authorId;
    /** 게시물 사진 주소. 받는 쪽이 다시 내려받는다. */
    private String imageUrl;
    private LocalDateTime mealAtKst;
}
