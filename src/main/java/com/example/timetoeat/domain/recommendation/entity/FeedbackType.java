package com.example.timetoeat.domain.recommendation.entity;

/** NOT_INTERESTED 는 메뉴(code)별, GOOD·BAD 는 추천 한 번에 하나(code ''). */
public enum FeedbackType {
    NOT_INTERESTED, GOOD, BAD;

    public boolean isRating() {
        return this != NOT_INTERESTED;
    }
}
