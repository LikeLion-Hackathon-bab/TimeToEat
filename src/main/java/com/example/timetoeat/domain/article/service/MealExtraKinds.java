package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.entity.MealExtraKind;
import com.example.timetoeat.domain.recommendation.service.MenuProfiles;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 같이 먹은 메뉴가 식사(MAIN)인지 곁들이(SIDE)인지 서버가 메뉴 표로 정한다. AI 판단은 쓰지 않는다.
 * menu-profile.json 의 m 이 1 이거나 extra-meals.tsv 에 있는 새 식사 메뉴면 MAIN, 나머지(반찬·김치·국, 모르는 코드)는 SIDE.
 */
@Component
@RequiredArgsConstructor
public class MealExtraKinds {

    private final MenuProfiles menuProfiles;

    public MealExtraKind of(String code) {
        return menuProfiles.isMeal(code) ? MealExtraKind.MAIN : MealExtraKind.SIDE;
    }

    /**
     * 같은 음식이면 같은 값(menu/same-dish.tsv 와 이름이 같은 코드 묶음). 사진 인식 후보에서 냉모밀·메밀국수처럼
     * 같은 음식이 두 칸을 차지하지 않게 할 때 쓴다. 사람이 고르는 메뉴 목록은 묶지 않는다.
     */
    public String dishOf(String code) {
        return menuProfiles.dishOf(code);
    }
}
