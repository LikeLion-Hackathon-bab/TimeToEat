package com.example.timetoeat.domain.article.dto.response;

import java.time.LocalDateTime;

/**
 * 글 고치기 결과. 화면은 이 version 으로 다음 고치기를 보낸다.
 * photoChanged 가 true 면 메뉴 인식을 다시 돈다(meal-suggestion 이 PENDING 부터 다시 시작).
 */
public record ArticleEditResponse(Long articleId, Long version, LocalDateTime editedAt, boolean photoChanged) {
}
