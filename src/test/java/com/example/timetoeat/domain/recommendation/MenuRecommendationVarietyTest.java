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
import java.util.ArrayList;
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
    void allergyMembersDoNotGetNewMenusWithoutIngredientInfo() {
        MemberCustomAllergy peanut = mock(MemberCustomAllergy.class);
        when(peanut.getLabel()).thenReturn("땅콩");
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(7L)).thenReturn(List.of(peanut));

        var items = service.recommendForMe(7L, 5).items();
        assertTrue(items.stream().noneMatch(i -> i.code().startsWith("9")), () -> items.toString());
    }

    @Test
    void newMealMenusOnlyNoBreadOrDessert() {
        List<String> codes = new ArrayList<>();
        profiles.extras().forEach(e -> codes.add(e.code()));
        assertFalse(codes.isEmpty());
        assertTrue(codes.stream().noneMatch(c -> c.startsWith("9101") || c.startsWith("9201")));
        assertTrue(codes.contains("96010001") || codes.stream().anyMatch(c -> c.startsWith("9601")));
    }

    private String kindOf(String code) {
        MenuProfiles.Profile p = profiles.get(code);
        if (p != null) return p.c().get(0);
        return profiles.extras().stream().filter(e -> e.code().equals(code)).findFirst().map(MenuProfiles.Extra::kind).orElse(null);
    }

    private static Item item(String code, String label) {
        return new Item(code, label, null, List.of());
    }
}
