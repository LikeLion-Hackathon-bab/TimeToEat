package com.example.timetoeat.domain.article.entity;

/**
 * 같이 먹은 메뉴의 종류. MAIN 은 한 끼 식사 메뉴(예: 짜장면과 같이 먹은 탕수육), SIDE 는 반찬·김치·국 같은 곁들이.
 * MAIN 만 최근 먹은 메뉴·추천 제외·"N명이 먹은"·통계에 들어간다. SIDE 는 내 정보 내려받기에만 나온다.
 */
public enum MealExtraKind {
    MAIN, SIDE
}
