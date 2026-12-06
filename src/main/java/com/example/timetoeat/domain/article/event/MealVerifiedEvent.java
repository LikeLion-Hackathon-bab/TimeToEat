package com.example.timetoeat.domain.article.event;

/**
 * 글이 식사로 처음 확인됨: 사진에서 음식을 찾았거나 글쓴이가 메뉴를 골라 글쓴이 식사 기록이 새로 생겼다.
 * 사진 인식은 글을 올린 뒤에 끝나므로, 식사 인증으로 셈하는 일(추천 보상·챌린지 달성 알림)을 이때 다시 본다.
 */
public record MealVerifiedEvent(Long articleId, Long authorId) {
}
