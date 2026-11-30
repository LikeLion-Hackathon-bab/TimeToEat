package com.example.timetoeat.domain.article.event;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 글을 고친 뒤(커밋 뒤) 할 일.
 *
 * @param newImageUrl 사진을 바꿨으면 새 주소, 아니면 null. 있으면 메뉴 인식을 다시 돌린다.
 * @param mealAtKst   새 사진 인식에 넘길 식사 시각(올린 시각을 넘지 않음)
 * @param addedTagIds 새로 태그(또는 다시 태그)한 회원. 태그 요청 알림을 보낸다.
 */
public record ArticleEditedEvent(Long articleId, Long authorId, String newImageUrl, LocalDateTime mealAtKst,
                                 List<Long> addedTagIds) {
    public ArticleEditedEvent {
        addedTagIds = List.copyOf(addedTagIds);
    }
}
