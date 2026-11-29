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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
 * 관심 없음은 다음 요청의 exclude_menus 로, 남의 기록 404, 추천 서버 실패 시 행 없음, 선택은 meal_log 를 만들지 않는다.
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

    @BeforeEach
    void answerWithFourMenus() {
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList()))
                .thenAnswer(inv -> answer(inv.getArgument(3), "03011010", "04012009", "08011008", "06011001"));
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
        assertEquals(4, first.get("items").size());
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
    void recommendServerFailureIs503AndLeavesNoRow() throws Exception {
        long me = member("추천실패").getId();
        when(gateway.recommendForMember(eq(me), anyInt(), anyInt(), anyList())).thenThrow(new IllegalStateException("down"));
        mvc.perform(get("/api/v1/recommendations/me").with(as(me)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("메뉴 추천 서버에 연결하지 못했어요."));
        assertEquals(0, rows("menu_recommendation", me));
    }

    @Test
    void excludeDropsRecentMealsButPenalizeMovesThemBack() throws Exception {
        var m = member("최근먹음");
        long me = m.getId();
        ate(m, "03011010");

        var ex = recommend(me, "?recentMode=EXCLUDE");
        verify(gateway).recommendForMember(eq(me), eq(3), eq(5), eq(List.of("03011010")));
        assertThat(ex.get("items").findValuesAsText("code"), not(hasItem("03011010")));

        var pen = recommend(me, "?recentMode=PENALIZE");
        verify(gateway).recommendForMember(eq(me), eq(3), eq(5), eq(List.of()));
        assertEquals("PENALIZE", pen.get("recentMode").asText());
        var items = pen.get("items");
        assertEquals(4, items.size());
        var last = items.get(3);
        assertEquals("03011010", last.get("code").asText(), "최근 먹은 메뉴는 뒤로");
        assertTrue(last.get("recent").asBoolean());
        assertTrue(last.get("reasons").toString().contains("최근에 먹은 메뉴예요"));
        assertFalse(items.get(0).get("recent").asBoolean());
    }

    @Test
    void selectionIsLastPickAndUnknownCodeIs400AndMealLogUntouched() throws Exception {
        long me = member("선택").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        long mealLogsBefore = jdbc.queryForObject("select count(*) from meal_log", Long.class);

        select(me, id, "04012009").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.selected.code").value("04012009"))
                .andExpect(jsonPath("$.data.selected.label").value("메뉴04012009"))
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
            feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"04012009\"}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.feedback.notInterested", org.hamcrest.Matchers.contains("04012009")));
        assertEquals(1, rows("menu_recommendation_feedback", me));
        assertEquals("메뉴04012009", jdbc.queryForObject("select label from menu_recommendation_feedback where member_id=?", String.class, me));

        feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"99999999\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RECOMMENDATION_ITEM"));
        feedback(me, id, "{\"type\":\"NOT_INTERESTED\"}").andExpect(status().isBadRequest());
        feedback(me, id, "{\"type\":\"WHAT\"}").andExpect(status().isBadRequest());

        feedback(me, id, "{\"type\":\"GOOD\"}").andExpect(jsonPath("$.data.feedback.rating").value("GOOD"));
        feedback(me, id, "{\"type\":\"GOOD\"}").andExpect(jsonPath("$.data.feedback.rating").value("GOOD"));
        feedback(me, id, "{\"type\":\"BAD\"}").andExpect(jsonPath("$.data.feedback.rating").value("BAD"));
        assertEquals(2, rows("menu_recommendation_feedback", me), "관심 없음 1 + 평가 1");

        mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "NOT_INTERESTED").param("code", "04012009").with(as(me)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.feedback.notInterested", empty()));
        mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "NOT_INTERESTED").param("code", "04012009").with(as(me)))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/recommendations/" + id + "/feedback").param("type", "BAD").with(as(me)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.feedback.rating").value(nullValue()));
        assertEquals(0, rows("menu_recommendation_feedback", me));
    }

    @Test
    void notInterestedGoesToNextRequestExcludeForSevenDays() throws Exception {
        long me = member("관심없음").getId();
        long id = recommend(me, "").get("recommendationId").asLong();
        feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"04012009\"}").andExpect(status().isOk());

        // 관심 없음이 바뀌어 요청 해시가 달라졌으니 캐시가 아니라 새로 부른다
        var next = recommend(me, "");
        assertFalse(next.get("cached").asBoolean());
        verify(gateway).recommendForMember(eq(me), anyInt(), anyInt(), eq(List.of("04012009")));
        assertThat(next.get("items").findValuesAsText("code"), not(hasItem("04012009")));
        assertThat(next.get("excludedCodes").toString(), containsString("04012009"));

        // PENALIZE 도 관심 없음은 뺀다
        recommend(me, "?recentMode=PENALIZE");
        verify(gateway, times(2)).recommendForMember(eq(me), anyInt(), anyInt(), eq(List.of("04012009")));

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
        when(gateway.recommendForMember(eq(me), anyInt(), eq(4), anyList())).thenReturn(new MenuRecommendationResponse(List.of(), List.of()));
        long newer = recommend(me, "?topK=4&recentMode=PENALIZE").get("recommendationId").asLong();
        select(me, older, "04012009").andExpect(status().isOk());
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
                .andExpect(jsonPath("$.data.content[1].itemCount").value(4))
                .andExpect(jsonPath("$.data.content[1].selected.code").value("04012009"))
                .andExpect(jsonPath("$.data.content[1].selected.label").value("메뉴04012009"))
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
        feedback(me, id, "{\"type\":\"NOT_INTERESTED\",\"code\":\"04012009\"}").andExpect(status().isOk());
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
