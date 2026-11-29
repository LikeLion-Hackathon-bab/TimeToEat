package com.example.timetoeat.domain.recommendation.dto;

import java.util.List;

/**
 * 개인화 메뉴 추천(SCR-24) 응답.
 * excludedCodes = 최근 식사 등으로 제외한 음식 코드.
 * personalized = 등록한 취향·알레르기나 최근 3일 식사 기록을 반영했는가. false 면 아직 반영할 정보가 없는 새 계정이다.
 * allergyFiltered = 등록한 알레르기(코드·직접 입력)로 메뉴를 걸렀는가. 재료는 메뉴 이름으로 추정한 값이라 화면이 확인 안내를 띄운다.
 * reasons 는 서버가 확인한 사실만 담는다. 근거가 없으면 빈 목록이다.
 */
public record MenuRecommendationResponse(
        List<Item> items,
        List<String> excludedCodes,
        boolean personalized,
        boolean allergyFiltered
) {
    public MenuRecommendationResponse(List<Item> items, List<String> excludedCodes) {
        this(items, excludedCodes, false, false);
    }

    public record Item(String code, String label, Double score, List<String> reasons) {
    }
}
