package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.service.PreferenceRevision;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse.Item;
import com.example.timetoeat.domain.recommendation.entity.MenuRecommendation;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.domain.recommendation.repository.MenuRecommendationFeedbackRepository;
import com.example.timetoeat.domain.recommendation.repository.MenuRecommendationRepository;
import com.example.timetoeat.infra.ai.RecommendGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 다시 추천·최근 먹은 메뉴에서 같은 음식(감자탕·뼈해장국)을 한 메뉴로 본다. */
class RecommendationHistorySameDishTest {
    private static final Instant NOW = Instant.parse("2026-12-11T03:00:00Z");

    private final RecommendGateway gateway = mock(RecommendGateway.class);
    private final MealLogRepository mealLogs = mock(MealLogRepository.class);
    private final MemberFoodPreferenceRepository prefs = mock(MemberFoodPreferenceRepository.class);
    private final MemberCustomAllergyRepository customs = mock(MemberCustomAllergyRepository.class);
    private final MemberCustomFoodRepository customFoods = mock(MemberCustomFoodRepository.class);
    private final MenuRecommendationRepository rows = mock(MenuRecommendationRepository.class);
    private final MenuRecommendationFeedbackRepository feedbacks = mock(MenuRecommendationFeedbackRepository.class);
    private final PreferenceRevision revision = mock(PreferenceRevision.class);
    private final ObjectMapper json = new ObjectMapper();
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("Asia/Seoul"));
    private RecommendationHistoryService history;

    @BeforeEach
    void setUp() {
        MenuProfiles profiles = spy(new MenuProfiles(json));
        doReturn(List.of()).when(profiles).extras(); // 추천 서버 후보만 본다
        MenuRecommendationService menus = new MenuRecommendationService(gateway, mealLogs, prefs, customs, customFoods, profiles, clock);
        history = new RecommendationHistoryService(menus, rows, feedbacks, revision, json, clock, mock(PlatformTransactionManager.class));
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of());
        when(mealLogs.countEatersSince(anyLong(), any())).thenReturn(List.of());
        when(prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(anyLong(), any())).thenReturn(List.of());
        when(customs.findByMember_IdOrderBySortOrderAscIdAsc(anyLong())).thenReturn(List.of());
        when(customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(anyLong(), any())).thenReturn(List.of());
        when(feedbacks.findCodesSince(anyLong(), any(), any())).thenReturn(List.of());
        when(revision.of(anyLong())).thenReturn("r1");
        when(rows.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList())).thenReturn(new MenuRecommendationResponse(
                List.of(new Item("04013024", "뼈해장국", 0.5, List.of()), new Item("06012005", "불고기", 0.5, List.of())), List.of()));
    }

    @Test
    void refreshTreatsSameDishAsAlreadyShown() {
        // 바로 앞 추천에 감자탕이 있었다. 다시 추천 1개는 뼈해장국(같은 음식)이 아니라 불고기
        String shown = json.writeValueAsString(List.of(new RecommendedItem("04013003", "감자탕", null, List.of(), 1, false)));
        MenuRecommendation previous = new MenuRecommendation(7L, "other", RecentMode.EXCLUDE, shown, "[]", false, false, false);
        when(rows.findTop3ByMemberIdAndCreatedAtGreaterThanEqualOrderByIdDesc(eq(7L), any())).thenReturn(List.of(previous));

        var res = history.recommend(7L, 1, RecentMode.EXCLUDE, true);

        assertEquals(List.of("불고기"), res.items().stream().map(MenuRecommendationResponse.Item::label).toList());
    }

    @Test
    void penalizeMovesSameDishAsRecentMealBack() {
        // 감자탕을 먹었다. 최근 먹은 메뉴를 뒤로 보내는 방식이면 뼈해장국도 뒤로, '최근에 먹은 메뉴예요'
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of("04013003"));
        when(rows.findFirstByMemberIdAndRequestHashAndCreatedAtGreaterThanEqualOrderByIdDesc(anyLong(), any(), any()))
                .thenReturn(java.util.Optional.empty());

        var res = history.recommend(7L, 2, RecentMode.PENALIZE, false);

        assertEquals(List.of("불고기", "뼈해장국"), res.items().stream().map(MenuRecommendationResponse.Item::label).toList());
        assertEquals(true, res.items().get(1).recent());
        assertEquals(true, res.items().get(1).reasons().contains(RecommendedItem.RECENT_REASON));
    }
}
