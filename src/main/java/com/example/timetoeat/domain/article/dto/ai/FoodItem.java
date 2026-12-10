package com.example.timetoeat.domain.article.dto.ai;

/**
 * food-clip /v1/infer 의 items[] 한 칸. 한 사진에서 찾은 메뉴 여러 개 중 하나.
 * main 은 인식 서버가 정한 대표(decided 와 같은 코드)인지. bbox 는 저장하지 않아 담지 않는다.
 */
public record FoodItem(String code, String label, double confidence, boolean main) {
}
