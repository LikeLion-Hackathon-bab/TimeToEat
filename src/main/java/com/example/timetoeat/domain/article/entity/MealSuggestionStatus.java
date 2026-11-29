package com.example.timetoeat.domain.article.entity;

/** 사진 인식 후보를 글쓴이가 어떻게 처리했는지. */
public enum MealSuggestionStatus {
    /** 아직 고르지 않음. 다시 추론하면 후보를 새로 덮어쓴다. */
    PENDING,
    /** 글쓴이가 후보나 메뉴 목록에서 하나를 골랐다. */
    CONFIRMED,
    /** 글쓴이가 "다 아니에요"를 눌렀다. 식사 기록을 남기지 않는다. */
    DISMISSED
}
