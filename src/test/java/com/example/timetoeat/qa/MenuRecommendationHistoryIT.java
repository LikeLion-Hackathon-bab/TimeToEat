package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.domain.recommendation.service.RecommendationCleanupService;
import com.example.timetoeat.domain.recommendation.service.RecommendationHistoryService;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.infra.ai.RecommendGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.example.timetoeat.domain.recommendation.service.MenuProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.*;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 추천 기록(#356): 추천 한 번 = 한 행, 10분 캐시·refresh·동시 요청 1회, 선택·피드백(멱등)·되돌리기·이력,
 * 관심 없음은 다음 요청의 exclude_menus 로, 남의 기록 404, 추천 서버 실패 시 메뉴 표 후보로 대신(캐시 안 함), 선택은 meal_log 를 만들지 않는다.
 * 거르기·줄 세우기·이유는 GET /recommendations 와 같다(#362): 알레르기 메뉴는 빠지고 근거 표시 값이 기록에 남는다.
 */
@AutoConfigureMockMvc
class MenuRecommendationHistoryIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RecommendationHistoryService history;
    @Autowired RecommendationCleanupService cleanup;
    @Autowired PreferenceCommandService preferences;
    @Autowired ArticleRepository articles;
    @Autowired MealLogRepository mealLogs;
    @Autowired DataSource dataSource;
    @Autowired com.example.timetoeat.domain.member.service.WithdrawalDataEraser eraser;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;
    @MockitoBean RecommendGateway gateway;
    // 이 시험은 기록·캐시를 본다. 새 메뉴를 후보에 더하는 것은 MenuRecommendationVarietyTest 에서 본다
    @MockitoSpyBean MenuProfiles menuProfiles;

    // 모두 menu-profile.json 의 한 끼 메뉴다. 08011008 은 재료 90020005, 06011001 은 프로필이 없다
    @BeforeEach
    void answerWithFourMenus() {
        doReturn(List.of()).when(menuProfiles).extras();
        // 시험 순서가 CI 시각(한국 아침이면 무거운 메뉴를 뒤로)에 따라 바뀌지 않게 한다. 아침 규칙은 MealTimeRecommendationTest
        doReturn(false).when(menuProfiles).heavyForBreakfast(anyString());
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList()))
                .thenAnswer(inv -> answer(inv.getArgument(3), "03011010", "03011003", "08011008", "06011001"));
    }

    private static MenuRecommendationResponse answer(List<String> exclude, String... codes) {
        var items = Arrays.stream(codes).filter(c -> !exclude.contains(c))
                .map(c -> new MenuRecommendationResponse.Item(c, "메뉴" + c, 0.5, List.of("취향"))).toList();
        return new MenuRecommendationResponse(items, new ArrayList<>(exclude));
    }

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private JsonNode data(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).get("data");
    }

    private JsonNode recommend(long me, String query) throws Exception {
        return data(mvc.perform(get("/api/v1/recommendations/me" + query).with(as(me))).andExpect(status().isOk()));
    }

    private ResultActions feedback(long me, long id, String body) throws Exception {
        return mvc.perform(post("/api/v1/recommendations/" + id + "/feedback").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions select(long me, long id, String code) throws Exception {
        return mvc.perform(post("/api/v1/recommendations/" + id + "/selection").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"));
    }

    private int rows(String table, long memberId) {
        return jdbc.queryForObject("select count(*) from " + table + " where member_id=?", Integer.class, memberId);
    }

    private void ate(MemberEntity m, String code) {
        var a = articles.save(Article.builder().author(m).imageUrl("https://cdn.example.com/qa.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build());
        mealLogs.save(MealLog.builder().article(a).member(m).code(code).label("메뉴" + code).confidence(0.9)
                .tsUtc(Instant.now().minusSeconds(3600)).build());
    }

    @Test
    void recordIsCreatedAndReusedForTenMinutesUntilRefresh() throws Exception {
        long me = member("추천기록").getId();
        var first = recommend(me, "?topK=3");
        assertFalse(first.get("cached").asBoolean());
        assertEquals("EXCLUDE", first.get("recentMode").asText());
        assertNotNull(first.get("createdAt").asText(null));
        assertEquals(3, first.get("items").size(), "후보는 넉넉히 받고 topK 만큼 준다");
        assertFalse(first.get("personalized").asBoolean(), "새 계정");
        assertFalse(first.get("items").get(0).get("recent").asBoolean(), "items 에 recent 필드");
        assertEquals("메뉴03011010", first.get("items").get(0).get("label").asText());
        assertTrue(first.get("excludedCodes").isArray());
        assertEquals(1, rows("menu_recommendation", me));

        var again = recommend(me, "?topK=3");
        assertTrue(again.get("cached").asBoolean());
        assertEquals(first.get("recommendationId").asLong(), again.get("recommendationId").asLong());
        verify(gateway, times(1)).recommendForMember(eq(me), anyInt(), anyInt(), anyList());

        // 조건이 다르면 다른 요청
        var other = recommend(me, "?topK=4");
        assertNotEquals(first.get("recommendationId").asLong(), other.get("recommendationId").asLong());

        var fresh = recommend(me, "?topK=3&refresh=true");
        assertFalse(fresh.get("cached").asBoolean());
        assertNotEquals(first.get("recommendationId").asLong(), fresh.get("recommendationId").asLong());
        verify(gateway, times(3)).recommendForMember(eq(me), anyInt(), anyInt(), anyList());
        assertEquals(3, rows("menu_recommendation", me));

        // 10분이 지나면 다시 부른다
        jdbc.update("update menu_recommendation set created_at = created_at - interval 11 minute where member_id=?", me);
        assertFalse(recommend(me, "?topK=3").get("cached").asBoolean());
        verify(gateway, times(4)).recommendForMember(eq(me), anyInt(), anyInt(), anyList());
    }

    @Test
    void refreshWithSameResultReturnsPreviousRowAsExhausted() throws Exception {
        long me = member("같은결과").getId();
        // 후보가 둘뿐이라 다시 추천해도 같은 두 메뉴가 같은 순서로 나온다
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList()))
                .thenAnswer(inv -> answer(inv.getArgument(3), "03011010", "03011003"));

        var first = recommend(me, "?topK=2");
        assertFalse(first.get("exhausted").asBoolean());
        long id = first.get("recommendationId").asLong();

        var again = recommend(me, "?topK=2&refresh=true");
        assertTrue(again.get("exhausted").asBoolean(), "더 보여 줄 메뉴가 없다");
        assertFalse(again.get("cached").asBoolean());
        assertEquals(id, again.get("recommendationId").asLong(), "앞 기록을 그대로 준다");
        assertEquals(first.get("items"), again.get("items"));
        assertEquals(1, rows("menu_recommendation", me), "같은 줄을 쌓지 않는다");
        verify(gateway, times(2)).recommendForMember(eq(me), anyInt(), anyInt(), anyList());

        // 결과가 달라지면 새 기록
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList()))
                .thenAnswer(inv -> answer(inv.getArgument(3), "03011010", "03011003", "08011008"));
        var changed = recommend(me, "?topK=2&refresh=true");
        assertFalse(changed.get("exhausted").asBoolean());
        assertNotEquals(id, changed.get("recommendationId").asLong());
        assertEquals(2, rows("menu_recommendation", me));

        // 30분이 지난 앞 기록과는 비교하지 않는다
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList()))
                .thenAnswer(inv -> answer(inv.getArgument(3), "03011010", "03011003"));
        recommend(me, "?topK=2&refresh=true");
        jdbc.update("update menu_recommendation set created_at = created_at - interval 31 minute where member_id=?", me);
        var later = recommend(me, "?topK=2&refresh=true");
        assertFalse(later.get("exhausted").asBoolean());
        assertEquals(4, rows("menu_recommendation", me));
    }

    @Test
    void changingTasteInvalidatesCache() throws Exception {
        long me = member("취향바뀜").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        preferences.saveOnboarding(me, OnboardingPreferenceRequest.builder()
                .likedCodes(List.of("90010002")).customAllergyLabels(List.of("새우")).build());
        var after = recommend(me, "");
        assertFalse(after.get("cached").asBoolean());
        assertNotEquals(id, after.get("recommendationId").asLong());
    }

    @Test
    void emptyResultIsRecordedToo() throws Exception {
        long me = member("빈추천").getId();
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList())).thenReturn(new MenuRecommendationResponse(List.of(), List.of()));
        var r = recommend(me, "");
        assertEquals(0, r.get("items").size());
        assertEquals(1, rows("menu_recommendation", me));
    }

    @Test
    void recommendServerFailureFallsBackAndIsNotCached() throws Exception {
        long me = member("대신추천").getId();
        // 생선(90020006) 알레르기. 대신 추천도 같은 거르기를 탄다
        preferences.saveOnboarding(me, OnboardingPreferenceRequest.builder().allergyCodes(List.of("90020006")).build());
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList())).thenThrow(new IllegalStateException("down"));

        var first = recommend(me, "?topK=5");
        assertTrue(first.get("degraded").asBoolean());
        assertFalse(first.get("cached").asBoolean());
        assertEquals(5, first.get("items").size());
        assertTrue(first.get("allergyFiltered").asBoolean());
        for (String code : first.get("items").findValuesAsString("code")) {
            var p = menuProfiles.get(code);
            assertNotNull(p, code);
            assertFalse(p.a().contains("90020006"), code + " 에 생선이 들었다");
        }
        assertEquals(1, rows("menu_recommendation", me), "선택·피드백이 이 id 로 오니 행은 남긴다");
        long id = first.get("recommendationId").asLong();
        feedback(me, id, "{\"type\":\"GOOD\"}").andExpect(status().isOk());

        // 대신 추천은 10분 캐시로 다시 주지 않는다. 다음 요청은 추천 서버를 다시 부른다
        var again = recommend(me, "?topK=5");
        assertFalse(again.get("cached").asBoolean());
        assertTrue(again.get("degraded").asBoolean());
        assertFalse(again.get("exhausted").asBoolean(), "대신 추천에는 '더 없음'을 붙이지 않는다");
        assertNotEquals(id, again.get("recommendationId").asLong());
        verify(gateway, times(2)).recommendForMember(eq(me), anyInt(), anyInt(), anyList());

        // 추천 서버가 돌아오면 보통 추천이 되고 그 결과는 캐시된다
        reset(gateway);
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList()))
                .thenAnswer(inv -> answer(inv.getArgument(3), "03011010", "03011003"));
        var ok = recommend(me, "?topK=5");
        assertFalse(ok.get("degraded").asBoolean());
        assertTrue(recommend(me, "?topK=5").get("cached").asBoolean());
    }

    @Test
    void excludeDropsRecentMealsButPenalizeMovesThemBack() throws Exception {
        var m = member("최근먹음");
        long me = m.getId();
        ate(m, "03011010");

        var ex = recommend(me, "?recentMode=EXCLUDE");
        verify(gateway).recommendForMember(eq(me), eq(3), eq(80), eq(List.of("03011010")));
        assertThat(ex.get("items").findValuesAsString("code"), not(hasItem("03011010")));
        assertTrue(ex.get("personalized").asBoolean(), "최근 식사를 반영했다");
        assertFalse(ex.get("tasteApplied").asBoolean());
        assertTrue(ex.get("items").get(0).get("reasons").toString().contains("최근 3일 동안 안 먹은 메뉴"));

        var pen = recommend(me, "?recentMode=PENALIZE");
        verify(gateway).recommendForMember(eq(me), eq(0), eq(80), eq(List.of()));
        assertEquals("PENALIZE", pen.get("recentMode").asText());
        var items = pen.get("items");
        assertEquals(4, items.size());
        var last = items.get(3);
        assertEquals("03011010", last.get("code").asText(), "최근 먹은 메뉴는 뒤로");
        assertTrue(last.get("recent").asBoolean());
        assertTrue(last.get("reasons").toString().contains("최근에 먹은 메뉴예요"));
        assertFalse(last.get("reasons").toString().contains("최근 3일 동안 안 먹은 메뉴"), "먹은 메뉴에 안 먹었다고 하지 않는다");
        assertFalse(items.get(0).get("recent").asBoolean());
        assertTrue(items.get(0).get("reasons").toString().contains("최근 3일 동안 안 먹은 메뉴"));
    }

    @Test
    void allergyMenusAreBlockedAndBasisFlagsAreKept() throws Exception {
        long me = member("알레르기").getId();
        // 08011008 은 재료 90020005 가 들었고, 06011001 은 재료를 모르니 알레르기가 있으면 올리지 않는다
        preferences.saveOnboarding(me, OnboardingPreferenceRequest.builder().allergyCodes(List.of("90020005")).build());

        var first = recommend(me, "");
        assertEquals(List.of("03011010", "03011003"), first.get("items").findValuesAsString("code"));
        assertTrue(first.get("personalized").asBoolean());
        assertTrue(first.get("tasteApplied").asBoolean());
        assertTrue(first.get("allergyFiltered").asBoolean());
        long id = first.get("recommendationId").asLong();
        assertEquals(Boolean.TRUE, jdbc.queryForObject("select allergy_filtered from menu_recommendation where id=?", Boolean.class, id));

        // 캐시·상세·이력도 같은 값을 준다
        var again = recommend(me, "");
        assertTrue(again.get("cached").asBoolean());
        assertEquals(first.get("items"), again.get("items"));
        assertTrue(again.get("allergyFiltered").asBoolean());
        assertTrue(again.get("tasteApplied").asBoolean());
        mvc.perform(get("/api/v1/recommendations/" + id).with(as(me))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].code", org.hamcrest.Matchers.contains("03011010", "03011003")))
                .andExpect(jsonPath("$.data.personalized").value(true))
                .andExpect(jsonPath("$.data.tasteApplied").value(true))
                .andExpect(jsonPath("$.data.allergyFiltered").value(true));
        mvc.perform(get("/api/v1/recommendations/me/history").with(as(me))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].recommendationId").value(id))
                .andExpect(jsonPath("$.data.content[0].itemCount").value(2))
                .andExpect(jsonPath("$.data.content[0].allergyFiltered").value(true));

        // PENALIZE 도 같은 거르기를 거친다
        var pen = recommend(me, "?recentMode=PENALIZE");
        assertThat(pen.get("items").findValuesAsString("code"), not(anyOf(hasItem("08011008"), hasItem("06011001"))));
        assertTrue(pen.get("allergyFiltered").asBoolean());
    }

    @Test
    void selectionIsLastPickAndUnknownCodeIs400AndMealLogUntouched() throws Exception {
        long me = member("선택").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        long mealLogsBefore = jdbc.queryForObject("select count(*) from meal_log", Long.class);

        select(me, id, "03011003").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.selected.code").value("03011003"))
                .andExpect(jsonPath("$.data.selected.label").value("메뉴03011003"))
                .andExpect(jsonPath("$.data.selected.selectedAt").isNotEmpty());
        select(me, id, "08011008").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.selected.code").value("08011008"));
        select(me, id, "99999999").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RECOMMENDATION_ITEM"));
        mvc.perform(post("/api/v1/recommendations/" + id + "/selection").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());

        assertEquals("08011008", jdbc.queryForObject("select selected_code from menu_recommendation where id=?", String.class, id));
        assertEquals(mealLogsBefore, jdbc.queryForObject("select count(*) from meal_log", Long.class), "선택은 식사 기록이 아니다");
        assertEquals(0, rows("meal_log", me));
    }

    @Test
    void feedbackIsIdempotentRatingIsSingleAndUndoWorks() throws Exception {
        long me = member("피드백").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        mvc.perform(get("/api/v1/recommendations/" + id).with(as(me))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.selected").value(nullValue()))
                .andExpect(jsonPath("$.data.feedback.notInterested", empty()))
                .andExpect(jsonPath("$.data.feedback.rating").value(nullValue()));

        for (int i = 0; i < 2; i++)
            feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"03011003\"}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.feedback.notInterested", org.hamcrest.Matchers.contains("03011003")));
        assertEquals(1, rows("menu_recommendation_feedback", me));
        assertEquals("메뉴03011003", jdbc.queryForObject("select label from menu_recommendation_feedback where member_id=?", String.class, me));

        feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"99999999\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RECOMMENDATION_ITEM"));
        feedback(me, id, "{\"type\":\"NOT_INTERESTED\"}").andExpect(status().isBadRequest());
        feedback(me, id, "{\"type\":\"WHAT\"}").andExpect(status().isBadRequest());

        feedback(me, id, "{\"type\":\"GOOD\"}").andExpect(jsonPath("$.data.feedback.rating").value("GOOD"));
        feedback(me, id, "{\"type\":\"GOOD\"}").andExpect(jsonPath("$.data.feedback.rating").value("GOOD"));
        feedback(me, id, "{\"type\":\"BAD\"}").andExpect(jsonPath("$.data.feedback.rating").value("BAD"));
        assertEquals(2, rows("menu_recommendation_feedback", me), "관심 없음 1 + 평가 1");

        mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "NOT_INTERESTED").param("code", "03011003").with(as(me)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.feedback.notInterested", empty()));
        mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "NOT_INTERESTED").param("code", "03011003").with(as(me)))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "BAD").with(as(me)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.feedback.rating").value(nullValue()));
        assertEquals(0, rows("menu_recommendation_feedback", me));
    }

    @Test
    void notInterestedGoesToNextRequestExcludeForSevenDays() throws Exception {
        long me = member("관심없음").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"03011003\"}").andExpect(status().isOk());

        // 관심 없음이 바뀌어 요청 해시가 달라졌으니 캐시가 아니라 새로 부른다
        var next = recommend(me, "");
        assertFalse(next.get("cached").asBoolean());
        verify(gateway).recommendForMember(eq(me), anyInt(), anyInt(), eq(List.of("03011003")));
        assertThat(next.get("items").findValuesAsString("code"), not(hasItem("03011003")));
        assertThat(next.get("excludedCodes").toString(), containsString("03011003"));

        // PENALIZE 도 관심 없음은 뺀다
        recommend(me, "?recentMode=PENALIZE");
        verify(gateway, times(2)).recommendForMember(eq(me), anyInt(), anyInt(), eq(List.of("03011003")));

        // 7일이 지나면 다시 추천될 수 있다
        jdbc.update("update menu_recommendation_feedback set created_at = created_at - interval 8 day where member_id=?", me);
        recommend(me, "?refresh=true");
        verify(gateway, times(2)).recommendForMember(eq(me), anyInt(), anyInt(), eq(List.of()));
    }

    @Test
    void othersRecordIs404() throws Exception {
        long owner = member("주인").getId(), stranger = member("남").getId();
        long id = recommend(owner, "").get("recommendationId").asLong();

        for (var r : List.of(
                mvc.perform(get("/api/v1/recommendations/" + id).with(as(stranger))),
                select(stranger, id, "03011010"),
                feedback(stranger, id, "{\"type\":\"GOOD\"}"),
                mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "GOOD").with(as(stranger))),
                mvc.perform(get("/api/v1/recommendations/999999999").with(as(owner)))))
            r.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RECOMMENDATION_NOT_FOUND"));
        assertNull(jdbc.queryForObject("select selected_code from menu_recommendation where id=?", String.class, id));
        assertEquals(0, rows("menu_recommendation_feedback", stranger));
        mvc.perform(get("/api/v1/recommendations/me/history").with(as(stranger)))
                .andExpect(jsonPath("$.data.content", empty()));
    }

    @Test
    void historyIsNewestFirstWithSelectionAndRating() throws Exception {
        long me = member("이력").getId();
        long older = recommend(me, "?topK=3").get("recommendationId").asLong();
        // PENALIZE 는 excludeDays 0 으로 부른다
        when(gateway.recommendForMember(eq(me), eq(0), anyInt(), anyList())).thenReturn(new MenuRecommendationResponse(List.of(), List.of()));
        long newer = recommend(me, "?topK=4&recentMode=PENALIZE").get("recommendationId").asLong();
        select(me, older, "03011003").andExpect(status().isOk());
        feedback(me, older, "{\"type\":\"GOOD\"}").andExpect(status().isOk());

        mvc.perform(get("/api/v1/recommendations/me/history?page=0&size=20").with(as(me))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].recommendationId").value(newer))
                .andExpect(jsonPath("$.data.content[0].recentMode").value("PENALIZE"))
                .andExpect(jsonPath("$.data.content[0].itemCount").value(0))
                .andExpect(jsonPath("$.data.content[0].topLabel").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].selected").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].rating").value(nullValue()))
                .andExpect(jsonPath("$.data.content[1].recommendationId").value(older))
                .andExpect(jsonPath("$.data.content[1].topLabel").value("메뉴03011010"))
                .andExpect(jsonPath("$.data.content[1].itemCount").value(3))
                .andExpect(jsonPath("$.data.content[1].selected.code").value("03011003"))
                .andExpect(jsonPath("$.data.content[1].selected.label").value("메뉴03011003"))
                .andExpect(jsonPath("$.data.content[1].rating").value("GOOD"))
                .andExpect(jsonPath("$.data.content[1].createdAt").isNotEmpty());
        mvc.perform(get("/api/v1/recommendations/me/history?page=0&size=1").with(as(me)))
                .andExpect(jsonPath("$.data.content", hasSize(1)));
    }

    @Test
    void tenConcurrentRequestsCallGatewayOnce() throws Exception {
        long me = member("동시").getId();
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList())).thenAnswer(inv -> {
            Thread.sleep(500);
            return answer(inv.getArgument(3), "03011010");
        });
        var pool = Executors.newFixedThreadPool(10);
        var start = new CountDownLatch(1);
        List<Future<Long>> fs = new ArrayList<>();
        for (int i = 0; i < 10; i++) fs.add(pool.submit(() -> {
            start.await();
            return history.recommend(me, 5, RecentMode.EXCLUDE, false).recommendationId();
        }));
        start.countDown();
        Set<Long> ids = new HashSet<>();
        for (var f : fs) ids.add(f.get(30, TimeUnit.SECONDS));
        pool.shutdown();

        verify(gateway, times(1)).recommendForMember(eq(me), anyInt(), anyInt(), anyList());
        assertEquals(1, ids.size(), "모두 같은 추천");
        assertEquals(1, rows("menu_recommendation", me));
    }

    @Test
    void recordsOlderThanNinetyDaysArePurgedWithFeedback() throws Exception {
        long me = member("정리").getId();
        long old = recommend(me, "?topK=3").get("recommendationId").asLong();
        feedback(me, old, "{\"type\":\"GOOD\"}").andExpect(status().isOk());
        long kept = recommend(me, "?topK=4").get("recommendationId").asLong();
        feedback(me, kept, "{\"type\":\"BAD\"}").andExpect(status().isOk());
        jdbc.update("update menu_recommendation set created_at = created_at - interval 91 day where id=?", old);

        assertTrue(cleanup.purgeExpired() >= 1);
        assertEquals(List.of(kept), jdbc.queryForList("select id from menu_recommendation where member_id=?", Long.class, me));
        assertEquals(List.of(kept), jdbc.queryForList("select recommendation_id from menu_recommendation_feedback where member_id=?", Long.class, me));
    }

    @Test
    void withdrawalErasesRecommendationRecords() throws Exception {
        long me = member("탈퇴추천").getId(), other = member("남은사람").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"03011003\"}").andExpect(status().isOk());
        recommend(other, "");

        var counts = new org.springframework.transaction.support.TransactionTemplate(txManager).execute(s -> eraser.erase(me));
        assertEquals(1, counts.get("menu_recommendation"));
        assertEquals(1, counts.get("menu_recommendation_feedback"));
        assertEquals(0, rows("menu_recommendation", me));
        assertEquals(0, rows("menu_recommendation_feedback", me));
        assertEquals(1, rows("menu_recommendation", other), "남의 기록은 그대로");
    }

    @Test
    void sqlFileMatchesHibernateTablesAndIsRepeatable() {
        var tables = List.of("menu_recommendation", "menu_recommendation_feedback");
        var hibernateColumns = columns(tables);
        var hibernateIndexes = indexes(tables);
        jdbc.execute("drop table menu_recommendation_feedback");
        jdbc.execute("drop table menu_recommendation");
        var sql = new ResourceDatabasePopulator(new FileSystemResource("db/menu_recommendation.sql"));
        sql.execute(dataSource);
        sql.execute(dataSource); // 두 번째는 아무 일도 없다
        assertEquals(hibernateColumns, columns(tables));
        assertEquals(hibernateIndexes, indexes(tables));
    }

    private List<Map<String, Object>> columns(List<String> tables) {
        return jdbc.queryForList("select table_name, column_name, column_type, is_nullable, column_key, column_default, extra "
                + "from information_schema.columns where table_schema = database() and table_name in (?, ?) "
                + "order by table_name, column_name", tables.get(0), tables.get(1));
    }

    private List<Map<String, Object>> indexes(List<String> tables) {
        return jdbc.queryForList("select table_name, index_name, non_unique, seq_in_index, column_name "
                + "from information_schema.statistics where table_schema = database() and table_name in (?, ?) "
                + "order by table_name, index_name, seq_in_index", tables.get(0), tables.get(1));
    }
}
