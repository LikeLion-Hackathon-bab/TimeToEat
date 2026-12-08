package com.example.timetoeat.domain.recommendation;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.preference.entity.FoodCode;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 한식만 나오던 문제: 추천 AI 는 원래 메뉴(대부분 한식)만 알고, 한식 좋아요면 한식이 위를 다 차지했다. */
class MenuRecommendationVarietyTest {
    private static final Instant NOW = Instant.parse("2026-12-04T09:00:00Z");
    private static final String KOREAN = "90010001";

    private final RecommendGateway gateway = mock(RecommendGateway.class);
    private final MealLogRepository mealLogs = mock(MealLogRepository.class);
    private final MemberFoodPreferenceRepository prefs = mock(MemberFoodPreferenceRepository.class);
    private final MemberCustomAllergyRepository customs = mock(MemberCustomAllergyRepository.class);
    private final MemberCustomFoodRepository customFoods = mock(MemberCustomFoodRepository.class);
    private final MenuProfiles profiles = new MenuProfiles(new ObjectMapper());
    private final MenuRecommendationService service = new MenuRecommendationService(
            gateway, mealLogs, prefs, customs, customFoods, profiles, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));

    // 실제 menu-profile.json 의 한식 식사 메뉴
    private static final List<Item> KOREAN_ONLY = List.of(
            item("06012005", "불고기"), item("04013008", "낙지탕"), item("02011015", "비빔냉면"),
            item("03011008", "참치죽"), item("01012004", "돌솥밥"), item("01013002", "곤드레밥"));

    @BeforeEach
    void setUp() {
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of());
        when(mealLogs.countEatersSince(anyLong(), any())).thenReturn(List.of());
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(anyLong(), any())).thenReturn(List.of());
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(anyLong())).thenReturn(List.of());
        when(customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(anyLong(), any())).thenReturn(List.of());
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList()))
                .thenReturn(new MenuRecommendationResponse(KOREAN_ONLY, List.of()));
    }

    @Test
    void newMenusOfOtherCuisinesJoinTheCandidates() {
        var items = service.recommendForMe(7L, 5).items();
        assertEquals(5, items.size());
        assertTrue(items.stream().anyMatch(i -> i.code().startsWith("9")), () -> "새 메뉴가 없어요: " + items);
    }

    @Test
    void likingKoreanStillLeavesRoomForOtherKinds() {
        FoodCode korean = mock(FoodCode.class);
        when(korean.getCode()).thenReturn(KOREAN);
        when(korean.getLabel()).thenReturn("한식");
        MemberFoodPreference like = mock(MemberFoodPreference.class);
        when(like.getFoodCode()).thenReturn(korean);
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(7L, PreferenceType.LIKE)).thenReturn(List.of(like));

        for (int run = 0; run < 20; run++) {
            var items = service.recommendForMe(7L, 5).items();
            Map<String, Integer> kinds = new HashMap<>();
            for (Item i : items) kinds.merge(kindOf(i.code()), 1, Integer::sum);
            assertEquals(3, kinds.getOrDefault(KOREAN, 0), () -> "한식은 절반(올림)까지: " + items);
            assertEquals(5, items.size());
        }
    }

    @Test
    void allergyMembersGetNewMenusOnlyWithoutTheirIngredient() {
        FoodCode wheat = mock(FoodCode.class);
        when(wheat.getCode()).thenReturn("90020007"); // 밀가루
        when(wheat.getLabel()).thenReturn("밀가루");
        MemberFoodPreference allergy = mock(MemberFoodPreference.class);
        when(allergy.getFoodCode()).thenReturn(wheat);
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(7L, PreferenceType.ALLERGY)).thenReturn(List.of(allergy));
        Map<String, MenuProfiles.Extra> extras = new HashMap<>();
        for (MenuProfiles.Extra e : profiles.extras()) extras.put(e.code(), e);

        boolean sawNew = false;
        for (int run = 0; run < 30; run++) {
            var items = service.recommendForMe(7L, 10).items();
            for (Item i : items) {
                MenuProfiles.Extra e = extras.get(i.code());
                if (e == null) continue;
                sawNew = true;
                assertFalse(e.profile().a().contains("90020007"), () -> "밀가루 든 새 메뉴: " + i);
            }
        }
        assertTrue(sawNew, "알레르기 재료가 적힌 새 메뉴는 알레르기 회원에게도 나온다");
    }

    @Test
    void newMenusWithoutIngredientInfoStayHiddenFromAllergyMembers() {
        MenuProfiles unknown = spy(new MenuProfiles(new ObjectMapper()));
        doReturn(List.of(new MenuProfiles.Extra("93010001", "피자",
                new MenuProfiles.Profile(1, List.of("90010004"), List.of()), false))).when(unknown).extras();
        MenuRecommendationService svc = new MenuRecommendationService(
                gateway, mealLogs, prefs, customs, customFoods, unknown, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));
        MemberCustomAllergy peanut = mock(MemberCustomAllergy.class);
        when(peanut.getLabel()).thenReturn("땅콩");
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(7L)).thenReturn(List.of(peanut));

        var items = svc.recommendForMe(7L, 10).items();
        assertTrue(items.stream().noneMatch(i -> i.code().startsWith("9")), () -> items.toString());
    }

    @Test
    void everyNewMenuRowHasAllergyColumn() {
        for (MenuProfiles.Extra e : profiles.extras())
            assertTrue(e.allergyKnown(), () -> e.code() + " " + e.label() + " 알레르기 칸 없음");
        MenuProfiles.Extra pizza = profiles.extras().stream().filter(e -> e.code().equals("93010001")).findFirst().orElseThrow();
        assertTrue(pizza.profile().a().containsAll(List.of("90020002", "90020007")), "피자는 유제품·밀가루");
        MenuProfiles.Extra gamba = profiles.extras().stream().filter(e -> e.code().equals("93010007")).findFirst().orElseThrow();
        assertTrue(gamba.profile().a().containsAll(List.of("90020005", "90020010")), "감바스는 갑각류와 싫어할 수 있는 비린 해산물 둘 다");
        MenuProfiles.Extra pork = profiles.extras().stream().filter(e -> e.code().equals("94010001")).findFirst().orElseThrow();
        assertTrue(pork.profile().a().containsAll(List.of("90020001", "90020007")), "삼겹살은 계란찜·쌈장 때문에 계란·밀가루");
    }

    @Test
    void dislikedIngredientPushesNewMenusBack() {
        FoodCode organ = mock(FoodCode.class);
        when(organ.getCode()).thenReturn("90020008"); // 내장류
        when(organ.getLabel()).thenReturn("내장류");
        MemberFoodPreference dislike = mock(MemberFoodPreference.class);
        when(dislike.getFoodCode()).thenReturn(organ);
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(7L, PreferenceType.DISLIKE)).thenReturn(List.of(dislike));

        for (int run = 0; run < 20; run++) {
            var items = service.recommendForMe(7L, 5).items();
            assertTrue(items.stream().noneMatch(i -> i.code().equals("94010007") || i.code().equals("95010001")),
                    () -> "막창구이·순대는 뒤로: " + items);
        }
    }

    @Test
    void snacksAndSidesAreNotNewMealCandidates() {
        List<String> codes = profiles.extras().stream().map(MenuProfiles.Extra::code).toList();
        for (String side : List.of("95010002", "95010003", "96010008", "96010020", "94010008", "92010001", "91010001"))
            assertFalse(codes.contains(side), side);
        assertEquals("90010002", profiles.kindOf("94010006"), "양꼬치는 중식");
        assertEquals(List.of("90010004", "90010007"), profiles.extras().stream()
                .filter(e -> e.code().equals("93010002")).findFirst().orElseThrow().profile().c(), "햄버거는 양식·패스트푸드");
    }

    @Test
    void itemsPickedAfterSkippingSeenAreMixedAgain() {
        // 다시 추천에서 본 메뉴를 건너뛰면 일식 새 메뉴만 남을 수 있다
        var picked = service.diversifyItems(List.of(item("96010001", "라멘"), item("96010002", "규동"), item("96010003", "가츠동"),
                item("96010004", "텐동"), item("06012005", "불고기"), item("97010006", "팟타이")), 5);
        assertEquals(List.of("라멘", "규동", "가츠동", "불고기", "팟타이"), picked.stream().map(Item::label).toList());
    }

    private String kindOf(String code) {
        return profiles.kindOf(code);
    }
    private static Item item(String code, String label) {
        return new Item(code, label, null, List.of());
    }
}
