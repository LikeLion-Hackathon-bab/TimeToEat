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
}
