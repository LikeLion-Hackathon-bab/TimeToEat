package com.example.timetoeat.domain.recommendation;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.preference.entity.FoodCode;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.MemberFoodPreference;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse.Item;
import com.example.timetoeat.domain.recommendation.service.MenuProfiles;
import com.example.timetoeat.domain.recommendation.service.MenuRecommendationService;
import com.example.timetoeat.infra.ai.RecommendGateway;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 개인 추천: 최근 3일 식사 코드를 넘기고(#297), 거르기·줄 세우기·이유 문구는 회원 데이터로 한다(#362). */
class MenuRecommendationServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-29T09:00:00Z");
    // 실제 menu-profile.json 의 값
    private static final Item SQUID_FRY = item("10011005", "오징어튀김");      // 곁들이
    private static final Item FISHCAKE_SOUP = item("04011011", "어묵국");     // 곁들이
    private static final Item OCTOPUS_STEW = item("04013008", "낙지탕");      // 한식, 특이 식감
    private static final Item BIBIM_NAENGMYEON = item("02011015", "비빔냉면"); // 한식, 계란·밀가루
    private static final Item TUNA_PORRIDGE = item("03011008", "참치죽");     // 한식, 생선
    private static final Item JJAMPPONG = item("02011029", "짬뽕");           // 중식
    private static final Item BULGOGI = item("06012005", "불고기");           // 한식

    private final RecommendGateway gateway = mock(RecommendGateway.class);
    private final MealLogRepository mealLogs = mock(MealLogRepository.class);
    private final MemberFoodPreferenceRepository prefs = mock(MemberFoodPreferenceRepository.class);
    private final MemberCustomAllergyRepository customs = mock(MemberCustomAllergyRepository.class);
    private final MemberCustomFoodRepository customFoods = mock(MemberCustomFoodRepository.class);
    // 이 시험들은 추천 서버 후보만 본다. 새 메뉴를 더하는 것은 MenuRecommendationVarietyTest 에서 본다
    private final MenuProfiles profiles = noExtras();
    private final MenuRecommendationService service = new MenuRecommendationService(
            gateway, mealLogs, prefs, customs, customFoods, profiles, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));

    private static MenuProfiles noExtras() {
        MenuProfiles p = spy(new MenuProfiles(new ObjectMapper()));
        doReturn(List.of()).when(p).extras();
        return p;
    }

    @BeforeEach
    void noDataByDefault() {
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of());
        when(mealLogs.countEatersSince(anyLong(), any())).thenReturn(List.of());
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(anyLong(), any())).thenReturn(List.of());
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(anyLong())).thenReturn(List.of());
        when(customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(anyLong(), any())).thenReturn(List.of());
    }

    private void aiReturns(Item... items) {
        // 추천 서버가 붙이는 여러 명 투표용 문구. 그대로 나가면 안 된다
        List<Item> withAiReasons = new ArrayList<>();
        for (Item i : items) withAiReasons.add(new Item(i.code(), i.label(), 0.7, List.of("전원 평균 취향 높음", "최근 3일 내 미섭취")));
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList()))
                .thenReturn(new MenuRecommendationResponse(withAiReasons, List.of()));
    }

    @Test
    void passesCodesEatenInLastThreeDays() {
        when(mealLogs.findCodesSince(7L, Instant.parse("2026-11-26T09:00:00Z"))).thenReturn(List.of("06011001"));
        aiReturns(BULGOGI);

        service.recommendForMe(7L, 5);

        verify(gateway).recommendForMember(7L, 3, 80, List.of("06011001"));
    }

    @Test
    void newAccountGetsMealsOnlyWithoutMadeUpReasons() {
        aiReturns(SQUID_FRY, FISHCAKE_SOUP, OCTOPUS_STEW, BIBIM_NAENGMYEON, TUNA_PORRIDGE);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("낙지탕", "비빔냉면", "참치죽"), labels(res));
        assertTrue(res.items().stream().allMatch(i -> i.reasons().isEmpty()), "근거가 없으면 이유를 비운다");
        assertFalse(res.personalized());
        assertFalse(res.allergyFiltered());
    }

    @Test
    void allergyAndCustomAllergyMenusAreRemoved() {
        givenPrefs(PreferenceType.ALLERGY, code("90020006", "생선"));
        MemberCustomAllergy octopus = custom(" 낙지 ");
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(7L)).thenReturn(List.of(octopus));
        aiReturns(OCTOPUS_STEW, TUNA_PORRIDGE, BIBIM_NAENGMYEON);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("비빔냉면"), labels(res));
        assertTrue(res.personalized());
        assertTrue(res.allergyFiltered(), "재료는 이름으로 추정한 값이라 화면이 확인 안내를 띄운다");
    }

    @Test
    void likedCuisineGoesFirstWithReasonAndDislikedGoesLast() {
        givenPrefs(PreferenceType.LIKE, code("90010002", "중식"));
        givenPrefs(PreferenceType.DISLIKE, code("90020012", "특이 식감"));
        aiReturns(OCTOPUS_STEW, BULGOGI, JJAMPPONG);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("짬뽕", "불고기", "낙지탕"), labels(res));
        assertEquals(List.of("좋아하는 중식 메뉴"), res.items().get(0).reasons());
        assertEquals(List.of(), res.items().get(1).reasons());
        assertEquals(List.of("싫어하는 음식이 들었을 수 있어요"), res.items().get(2).reasons());
        assertFalse(res.allergyFiltered());
    }

    @Test
    void customFoodsMoveMenusByNameAndOneLetterIsIgnored() {
        // 목은 when(...) 밖에서 먼저 만든다(안에서 만들면 UnfinishedStubbingException)
        List<MemberCustomFood> likes = List.of(food("불고기"));
        List<MemberCustomFood> dislikes = List.of(food("짬뽕"), food("냉"));
        when(customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(7L, PreferenceType.LIKE))
                .thenReturn(likes);
        when(customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(7L, PreferenceType.DISLIKE))
                .thenReturn(dislikes);
        aiReturns(JJAMPPONG, BIBIM_NAENGMYEON, BULGOGI);

        MenuRecommendationResponse res = service.recommendForMe(7L, 5);

        // 불고기 +1 앞으로, 짬뽕 -2 뒤로. 한 글자 "냉"은 비빔냉면을 밀지 않는다
        assertEquals(List.of("불고기", "비빔냉면", "짬뽕"), labels(res));
        assertEquals("좋아하는 불고기 메뉴", res.items().get(0).reasons().get(0));
        assertEquals("싫어하는 음식이 들었을 수 있어요", res.items().get(2).reasons().get(0));
        assertTrue(res.tasteApplied());
    }

    @Test
    void popularMenusComeFirstAndSayHowManyAteOnlyFromThree() {
        when(mealLogs.countEatersSince(eq(7L), eq(Instant.parse("2026-11-15T09:00:00Z"))))
                .thenReturn(List.of(new Object[]{"06012005", 4L}, new Object[]{"02011029", 2L}));
        aiReturns(OCTOPUS_STEW, JJAMPPONG, BULGOGI);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("불고기", "짬뽕", "낙지탕"), labels(res));
        assertEquals(List.of("최근 2주 4명이 먹은 메뉴"), res.items().get(0).reasons());
        assertEquals(List.of(), res.items().get(1).reasons(), "2명은 누군지 짐작할 수 있어 숫자를 보여 주지 않는다");
    }

    @Test
    void notEatenReasonOnlyWhenThereAreRecentMeals() {
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of("06011001"));
        aiReturns(BULGOGI);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("최근 3일 동안 안 먹은 메뉴"), res.items().get(0).reasons());
        assertTrue(res.personalized());
        assertFalse(res.tasteApplied(), "취향은 등록하지 않았다");
    }

    @Test
    void recentMenuKeptForPenalizeIsNotCalledNotEaten() {
        // 추천 기록(PENALIZE)은 최근 먹은 메뉴를 빼지 않고 excludeDays 0 으로 부른다
        aiReturns(BULGOGI, JJAMPPONG);

        var res = service.recommend(7L, 5, List.of(), 0, List.of("06012005"));

        verify(gateway).recommendForMember(7L, 0, 80, List.of());
        assertEquals(List.of("불고기", "짬뽕"), labels(res));
        assertEquals(List.of(), res.items().get(0).reasons(), "먹은 메뉴에 안 먹었다고 하지 않는다");
        assertEquals(List.of("최근 3일 동안 안 먹은 메뉴"), res.items().get(1).reasons());
        assertTrue(res.personalized());
    }

    @Test
    void excludedCodesAreDroppedEvenIfServerReturnsThem() {
        aiReturns(BULGOGI, JJAMPPONG);

        assertEquals(List.of("짬뽕"), labels(service.recommend(7L, 5, List.of("06012005"), 3, List.of())));
    }

    @Test
    void sameLabelIsShownOnce() {
        aiReturns(BULGOGI, item("99999999", "불고기"), JJAMPPONG);

        assertEquals(List.of("불고기", "짬뽕"), labels(service.recommendForMe(7L, 5)));
    }

    @Test
    void topKIsKeptBetweenOneAndTen() {
        List<Item> many = List.of(BULGOGI, JJAMPPONG, OCTOPUS_STEW, BIBIM_NAENGMYEON, TUNA_PORRIDGE);
        aiReturns(many.toArray(Item[]::new));
        assertEquals(5, service.recommendForMe(7L, 99).items().size());
        assertEquals(1, service.recommendForMe(7L, 0).items().size());
    }

    @Test
    void recommendServerFailureFallsBackToLocalMealsWithSameFilters() {
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList())).thenThrow(new IllegalStateException("down"));
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of("06012005")); // 불고기를 최근에 먹었다
        givenPrefs(PreferenceType.ALLERGY, code("90020006", "생선"));
        MemberCustomAllergy shrimp = custom("새우");
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(7L)).thenReturn(List.of(shrimp));

        // 후보를 무작위로 섞으니 여러 번 본다
        for (int i = 0; i < 30; i++) {
            MenuRecommendationResponse res = service.recommendForMe(7L, 5);
            assertTrue(res.degraded());
            assertEquals(5, res.items().size());
            assertTrue(res.allergyFiltered());
            assertEquals(List.of("06012005"), res.excludedCodes());
            assertEquals(5, res.items().stream().map(Item::label).distinct().count());
            for (Item it : res.items()) {
                MenuProfiles.Profile p = profiles.get(it.code());
                assertNotNull(p, it.code());
                assertTrue(p.meal(), it.label() + " 은 식사 메뉴");
                assertFalse(p.a().contains("90020006"), it.label() + " 에 생선이 들었다");
                assertFalse(it.label().contains("새우"), it.label());
                assertNotEquals("06012005", it.code(), "최근 먹은 메뉴는 뺀다");
                assertFalse(it.label().matches("\\d+"), "이름 없는 코드는 쓰지 않는다");
            }
        }
    }

    @Test
    void recommendServerAnswerIsNotDegraded() {
        aiReturns(BULGOGI);
        assertFalse(service.recommendForMe(7L, 5).degraded());
    }

    @Test
    void localMealsHaveNamesAndAreMeals() {
        List<MenuProfiles.Meal> meals = profiles.localMeals();
        assertTrue(meals.size() > 100, "식사 메뉴 " + meals.size());
        for (MenuProfiles.Meal m : meals) {
            assertTrue(profiles.get(m.code()).meal());
            assertNotEquals(m.code(), m.label());
        }
    }

    @Test
    void profileFileHasAllRecommendMenus() {
        assertEquals(405, new MenuProfiles(new ObjectMapper()).size());
    }

    // 같은 음식 묶음(same-dish.tsv)과 이름이 같은 두 코드
    private static final Item GAMJATANG = item("04013003", "감자탕");
    private static final Item BONE_SOUP = item("04013024", "뼈해장국");
    private static final Item SOMEORI_A = item("01015017", "소머리국밥");
    private static final Item SOMEORI_B = item("04011009", "소머리국밥");

    @Test
    void sameDishAsRecentMealIsExcludedToo() {
        // 감자탕을 먹었으면 뼈해장국도 최근에 먹은 메뉴다
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of("04013003"));
        aiReturns(BONE_SOUP, BULGOGI);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("불고기"), labels(res));
    }

    @Test
    void sameDishShowsOnlyOnce() {
        aiReturns(BONE_SOUP, GAMJATANG, BULGOGI);

        var res = service.recommendForMe(7L, 5);

        assertEquals(List.of("뼈해장국", "불고기"), labels(res));
    }

    @Test
    void otherCodeWithSameNameIsNotCalledNotEaten() {
        // 최근 먹은 메뉴를 빼지 않는 경우(PENALIZE). 같은 이름 다른 코드에 '안 먹은 메뉴'를 붙이지 않는다
        aiReturns(SOMEORI_B, BULGOGI);

        var res = service.recommend(7L, 5, List.of(), 0, List.of("01015017"));

        assertEquals(List.of("소머리국밥", "불고기"), labels(res));
        assertFalse(res.items().get(0).reasons().contains("최근 3일 동안 안 먹은 메뉴"), res.items().get(0).reasons().toString());
        assertTrue(res.items().get(1).reasons().contains("최근 3일 동안 안 먹은 메뉴"));
    }

    private static Item item(String code, String label) {
        return new Item(code, label, null, List.of());
    }

    private static List<String> labels(MenuRecommendationResponse res) {
        return res.items().stream().map(Item::label).toList();
    }

    private static FoodCode code(String code, String label) {
        FoodCode f = mock(FoodCode.class);
        when(f.getCode()).thenReturn(code);
        when(f.getLabel()).thenReturn(label);
        return f;
    }

    private void givenPrefs(PreferenceType type, FoodCode... codes) {
        List<MemberFoodPreference> list = new ArrayList<>();
        for (FoodCode c : codes) {
            MemberFoodPreference p = mock(MemberFoodPreference.class);
            when(p.getFoodCode()).thenReturn(c);
            list.add(p);
        }
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(7L, type)).thenReturn(list);
    }

    private static MemberCustomAllergy custom(String label) {
        MemberCustomAllergy a = mock(MemberCustomAllergy.class);
        when(a.getLabel()).thenReturn(label);
        return a;
    }

    private static MemberCustomFood food(String label) {
        MemberCustomFood f = mock(MemberCustomFood.class);
        when(f.getLabel()).thenReturn(label);
        return f;
    }
}
