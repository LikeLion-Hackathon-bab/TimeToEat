package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse.Item;
import com.example.timetoeat.infra.ai.RecommendGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 아침(한국 시각 5~10시 전)에는 치킨·족발 같은 무거운 메뉴를 뒤로 보낸다. 모자라면 채운다. */
class MealTimeRecommendationTest {
    // 한국 시각 아침 7시 30분, 낮 12시
    private static final Instant MORNING = Instant.parse("2026-12-11T22:30:00Z");
    private static final Instant NOON = Instant.parse("2026-12-12T03:00:00Z");

    private static final Item CHICKEN = item("10012005", "양념치킨");
    private static final Item JOKBAL = item("05012005", "족발");
    private static final Item SAMGYEOP = item("94010001", "삼겹살");
    private static final Item GUKBAP = item("01015018", "돼지국밥");
    private static final Item GIMBAP = item("01016020", "일반김밥");
    private static final Item DOENJANG = item("04017001", "된장찌개");

    private final RecommendGateway gateway = mock(RecommendGateway.class);
    private final MealLogRepository mealLogs = mock(MealLogRepository.class);
    private final MemberFoodPreferenceRepository prefs = mock(MemberFoodPreferenceRepository.class);
    private final MemberCustomAllergyRepository customs = mock(MemberCustomAllergyRepository.class);
    private final MemberCustomFoodRepository customFoods = mock(MemberCustomFoodRepository.class);

    private static Item item(String code, String label) {
        return new Item(code, label, 0.5, List.of());
    }

    private MenuRecommendationService at(Instant now) {
        MenuProfiles p = spy(new MenuProfiles(new ObjectMapper()));
        doReturn(List.of()).when(p).extras(); // 추천 서버 후보만 본다
        return new MenuRecommendationService(gateway, mealLogs, prefs, customs, customFoods, p, Clock.fixed(now, ZoneId.of("UTC")));
    }

    private void aiReturns(Item... items) {
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList()))
                .thenReturn(new MenuRecommendationResponse(List.of(items), List.of()));
    }

    private static List<String> labels(MenuRecommendationResponse r) {
        return r.items().stream().map(Item::label).toList();
    }

    @BeforeEach
    void noData() {
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of());
        when(mealLogs.countEatersSince(anyLong(), any())).thenReturn(List.of());
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(anyLong(), any())).thenReturn(List.of());
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(anyLong())).thenReturn(List.of());
        when(customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(anyLong(), any())).thenReturn(List.of());
    }

    @Test
    void morningSkipsHeavyMenusWhenLightOnesAreEnough() {
        aiReturns(CHICKEN, JOKBAL, SAMGYEOP, GUKBAP, GIMBAP, DOENJANG);

        var res = at(MORNING).recommend(1L, 3, List.of(), 3, List.of());

        assertEquals(List.of("돼지국밥", "일반김밥", "된장찌개"), labels(res));
    }

    @Test
    void noonKeepsTheUsualOrder() {
        aiReturns(CHICKEN, JOKBAL, GUKBAP, GIMBAP);

        var res = at(NOON).recommend(1L, 2, List.of(), 3, List.of());

        assertEquals(List.of("양념치킨", "족발"), labels(res));
    }

    @Test
    void morningFillsWithHeavyMenusInsteadOfReturningEmpty() {
        aiReturns(CHICKEN, JOKBAL, GUKBAP);

        var res = at(MORNING).recommend(1L, 3, List.of(), 3, List.of());

        // 가벼운 메뉴가 먼저, 모자란 자리는 무거운 메뉴로 채운다
        assertEquals("돼지국밥", labels(res).get(0));
        assertEquals(3, res.items().size());
    }

    @Test
    void breakfastIsFiveToTenKoreanTime() {
        assertFalse(MenuRecommendationService.isBreakfast(Instant.parse("2026-12-11T19:59:00Z"))); // 4:59
        assertTrue(MenuRecommendationService.isBreakfast(Instant.parse("2026-12-11T20:00:00Z")));  // 5:00
        assertTrue(MenuRecommendationService.isBreakfast(Instant.parse("2026-12-12T00:59:00Z")));  // 9:59
        assertFalse(MenuRecommendationService.isBreakfast(Instant.parse("2026-12-12T01:00:00Z"))); // 10:00
    }
}
