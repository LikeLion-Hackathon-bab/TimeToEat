package com.example.timetoeat.domain.recommendation.dto;

import java.util.List;

/**
 * 개인화 메뉴 추천(SCR-24) 응답.
 * excludedCodes = 최근 식사 등으로 제외한 음식 코드.
 * personalized = 등록한 취향·알레르기나 최근 3일 식사 기록을 반영했는가. false 면 아직 반영할 정보가 없는 새 계정이다.
 * tasteApplied = 등록한 취향·알레르기를 반영했는가(최근 식사만 있으면 false).
 * allergyFiltered = 등록한 알레르기(코드·직접 입력)가 있어 그 기준으로 걸렀는가(실제로 빠진 메뉴가 없어도 true). 재료는 메뉴 이름으로 추정한 값이라 화면이 확인 안내를 띄운다.
 * degraded = 추천 서버가 실패해 메뉴 표의 식사 메뉴로 대신 추천했다(#516). 거르기·순위·이유는 같다.
 * reasons 는 서버가 확인한 사실만 담는다. 근거가 없으면 빈 목록이다.
 */
public record MenuRecommendationResponse(
        List<Item> items,
        List<String> excludedCodes,
        boolean personalized,
        boolean tasteApplied,
        boolean allergyFiltered,
        boolean degraded
) {
    public MenuRecommendationResponse(List<Item> items, List<String> excludedCodes) {
        this(items, excludedCodes, false, false, false, false);
    }

    /**
     * score 는 추천 서버 점수다. 지금 서버는 취향을 무작위로 만들어 의미가 없다(화면은 쓰지 않는다).
     * recent = 최근 3일 안에 먹은 메뉴(recentMode=PENALIZE 일 때만 true 가 될 수 있다).
     */
    public record Item(String code, String label, Double score, List<String> reasons, boolean recent) {
        public Item(String code, String label, Double score, List<String> reasons) {
            this(code, label, score, reasons, false);
        }
    }
}
