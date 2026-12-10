package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.FoodItem;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.request.CreateArticleRequest;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.article.service.ArticleTagService;
import com.example.timetoeat.domain.member.export.DataExportFileBuilder;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.infra.ai.AiGateway;
import com.example.timetoeat.infra.ai.ArticleImageFetcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 같이 먹은 메뉴(meal_extra): 인식 items → extraCandidates, PUT extras, 읽기 쿼리(태그된 친구까지), 대표 바꾸기·"다 아니에요" 정리,
 * 동시 PUT 의 revision 충돌. AI 서버와 사진 내려받기만 대역이고 나머지는 실제 MySQL 에 쓴다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.ai.outbound-key=qa-ai-key", "app.ai.food-retry-delays-millis=50,50"})
class MealExtrasIT extends QaIntegrationSupport {
    private static final String JJAJANG = "02011027", TANGSUYUK = "10012008", DANMUJI = "11011002";

    @Autowired MockMvc mvc;
    @Autowired ArticleTagService tagService;
    @Autowired ArticleCommandService articles;
    @Autowired MealLogRepository mealLogs;
    @Autowired DataExportFileBuilder exportBuilder;
    @MockitoBean AiGateway ai;
    @MockitoBean ArticleImageFetcher imageFetcher;

    @BeforeEach
    void fakeDownload() throws Exception {
        when(imageFetcher.fetch(anyString())).thenAnswer(i -> Files.createTempFile("qa-img-", ".jpg"));
    }

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long article(long authorId, List<Long> tagged) throws InterruptedException {
        long id = articles.createArticle(CreateArticleRequest.builder()
                .imageUrl("https://cdn.example.com/articles/qa-extras.jpg")
                .mealTime(LocalTime.of(0, 30))
                .taggedMemberIds(tagged)
                .method(UploadMethod.ALBUM)
                .build(), authorId);
        for (Long t : tagged) {
            Long tagId = jdbc.queryForObject("select id from article_tag where article_id=? and tagged_member_id=?", Long.class, id, t);
            tagService.accept(tagId, t);
        }
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            var rows = jdbc.queryForList("select analysis_status from meal_suggestion where article_id=?", String.class, id);
            if (rows.contains("SUCCEEDED")) return id;
            Thread.sleep(50);
        }
        fail("인식이 끝나지 않았다");
        return id;
    }

    private void aiSees(String decided, List<FoodItem> items) {
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                decided, "자장면", 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9)),
                InferenceResultDto.UNKNOWN_CODE.equals(decided) ? List.of() : List.of(new FoodCandidate(decided, "자장면", 0.9)))
                .withItems(items));
    }

    private org.springframework.test.web.servlet.ResultActions putExtras(long articleId, long me, String json) throws Exception {
        return mvc.perform(put("/api/v1/articles/" + articleId + "/meal-suggestion/extras").with(as(me)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void candidatesThenPickThenReadsThenCleanup() throws Exception {
        var author = member("같이먹은글쓴이");
        var friend = member("같이먹은친구");
        befriend(author, friend);
        aiSees(JJAJANG, List.of(new FoodItem(JJAJANG, "자장면", 0.9, true),
                new FoodItem(TANGSUYUK, "탕수육", 0.41, false), new FoodItem(DANMUJI, "단무지무침", 0.3, false)));
        long id = article(author.getId(), List.of(friend.getId()));
        String base = "/api/v1/articles/" + id + "/meal-suggestion";

        // 1) 인식 결과: 대표는 자동 저장, 나머지는 후보(기본 선택 안 됨)
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.code").value(JJAJANG))
                .andExpect(jsonPath("$.extras.length()").value(0))
                .andExpect(jsonPath("$.extraCandidates.length()").value(2))
                .andExpect(jsonPath("$.extraCandidates[0].code").value(TANGSUYUK))
                .andExpect(jsonPath("$.extraCandidates[0].kind").value("MAIN"))
                .andExpect(jsonPath("$.extraCandidates[1].kind").value("SIDE"));
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_extra where article_id=?", Integer.class, id));

        // 2) 막는 경우
        putExtras(id, friend.getId(), "{\"codes\":[\"" + TANGSUYUK + "\"]}").andExpect(status().isForbidden());
        putExtras(id, author.getId(), "{\"codes\":[\"" + JJAJANG + "\"]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MEAL_EXTRA_SAME_AS_MAIN"));
        putExtras(id, author.getId(), "{\"codes\":[\"99999999\"]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_MEAL_CANDIDATE"));
        putExtras(id, author.getId(), "{\"codes\":[\"01011001\",\"01014004\",\"04017001\",\"10012008\",\"11011002\",\"12011008\"]}")
                .andExpect(status().isBadRequest());
        putExtras(id, author.getId(), "{}").andExpect(status().isBadRequest());

        // 3) 저장: 종류는 서버가 정한다, revision 이 오른다
        putExtras(id, author.getId(), "{\"codes\":[\"" + TANGSUYUK + "\",\"" + DANMUJI + "\"],\"revision\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.extras.length()").value(2))
                .andExpect(jsonPath("$.extras[0].kind").value("MAIN"))
                .andExpect(jsonPath("$.extras[1].kind").value("SIDE"));
        putExtras(id, author.getId(), "{\"codes\":[],\"revision\":0}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEAL_SUGGESTION_CONFLICT"));
        assertEquals(Map.of("MAIN", 1L, "SIDE", 1L), Map.of(
                "MAIN", jdbc.queryForObject("select count(*) from meal_extra where article_id=? and kind='MAIN'", Long.class, id),
                "SIDE", jdbc.queryForObject("select count(*) from meal_extra where article_id=? and kind='SIDE'", Long.class, id)));

        // 4) 읽기: 태그를 수락한 친구도 MAIN 만 먹은 것으로 본다
        Instant since = Instant.now().minus(3, ChronoUnit.DAYS);
        assertEquals(java.util.Set.of(JJAJANG, TANGSUYUK), java.util.Set.copyOf(mealLogs.findCodesSince(friend.getId(), since)));
        mvc.perform(get("/api/v1/articles/meals/recent").with(as(friend.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code", hasItem(TANGSUYUK)))
                .andExpect(jsonPath("$.items[*].code", not(hasItem(DANMUJI))));
        // 내 정보 내려받기에는 반찬까지
        @SuppressWarnings("unchecked")
        var exported = (List<Map<String, Object>>) exportBuilder.build(author.getId(), OffsetDateTime.now()).get("articles");
        assertEquals(List.of("자장면", "탕수육", "단무지무침"), exported.get(0).get("meals"));

        // 5) 대표를 같이 먹은 메뉴에 있던 탕수육으로 바꾸면 탕수육은 같이 먹은 메뉴에서 빠진다
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + TANGSUYUK + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.code").value(TANGSUYUK))
                .andExpect(jsonPath("$.extras.length()").value(1))
                .andExpect(jsonPath("$.extras[0].code").value(DANMUJI))
                .andExpect(jsonPath("$.extraCandidates[*].code", not(hasItem(TANGSUYUK))));

        // 6) 다 아니에요: 같이 먹은 메뉴도 지운다
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extras.length()").value(0));
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_extra where article_id=?", Integer.class, id));
        // 대표가 없으면 409
        putExtras(id, author.getId(), "{\"codes\":[\"" + DANMUJI + "\"]}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEAL_EXTRA_NO_MAIN"));
    }

    /** items 를 주지 않는 옛 인식 서버: 지금과 똑같이 동작하고 후보는 빈 목록. */
    @Test
    void oldFoodClipWithoutItemsBehavesAsBefore() throws Exception {
        var author = member("옛인식서버");
        aiSees(JJAJANG, List.of());
        long id = article(author.getId(), List.of());
        mvc.perform(get("/api/v1/articles/" + id + "/meal-suggestion").with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.code").value(JJAJANG))
                .andExpect(jsonPath("$.candidates.length()").value(1))
                .andExpect(jsonPath("$.extraCandidates.length()").value(0))
                .andExpect(jsonPath("$.extras.length()").value(0));
        assertEquals("[]", jdbc.queryForObject("select extra_candidates_json from meal_suggestion where article_id=?", String.class, id));
    }

    /** 같은 revision 으로 두 기기가 동시에 저장하면 하나만 되고 하나는 409. 잠금 순서가 choose 와 같아 교착도 없다. */
    @Test
    void concurrentPutsWithSameRevisionOneWins() throws Exception {
        var author = member("동시같이먹은");
        aiSees(JJAJANG, List.of());
        long id = article(author.getId(), List.of());
        int rev = jdbc.queryForObject("select revision from meal_suggestion where article_id=?", Integer.class, id);

        var pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch start = new CountDownLatch(1);
            java.util.concurrent.Callable<Integer> extras = () -> {
                start.await();
                return putExtras(id, author.getId(), "{\"codes\":[\"" + TANGSUYUK + "\"],\"revision\":" + rev + "}")
                        .andReturn().getResponse().getStatus();
            };
            java.util.concurrent.Callable<Integer> extras2 = () -> {
                start.await();
                return putExtras(id, author.getId(), "{\"codes\":[\"" + DANMUJI + "\"],\"revision\":" + rev + "}")
                        .andReturn().getResponse().getStatus();
            };
            java.util.concurrent.Callable<Integer> choose = () -> {
                start.await();
                return mvc.perform(put("/api/v1/articles/" + id + "/meal-suggestion").with(as(author.getId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + JJAJANG + "\",\"revision\":" + rev + "}"))
                        .andReturn().getResponse().getStatus();
            };
            var a = pool.submit(extras);
            var b = pool.submit(extras2);
            var c = pool.submit(choose);
            start.countDown();
            List<Integer> codes = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS), c.get(20, TimeUnit.SECONDS));
            assertEquals(1, codes.stream().filter(s -> s == 200).count(), codes.toString());
            assertEquals(2, codes.stream().filter(s -> s == 409).count(), codes.toString());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(rev + 1, jdbc.queryForObject("select revision from meal_suggestion where article_id=?", Integer.class, id));
        assertTrue(jdbc.queryForObject("select count(*) from meal_extra where article_id=?", Integer.class, id) <= 1);
    }

    /** 운영(ddl-auto=validate)용 db/meal_extra.sql 이 Hibernate 가 만든 표와 열·색인·외래 키 모양이 같고, 두 번 돌려도 된다. */
    @Test
    void migrationMatchesTheEntityTable() throws Exception {
        String sql = Files.readString(java.nio.file.Path.of("db/meal_extra.sql")).replaceAll("(?m)--.*$", "")
                .replace("meal_extra", "meal_extra_sqlcheck");
        jdbc.execute("drop table if exists meal_extra_sqlcheck");
        try {
            for (int round = 0; round < 2; round++) jdbc.execute(sql.trim().replaceAll(";\\s*$", ""));
            String cols = "select column_name, column_type, is_nullable, extra from information_schema.columns"
                    + " where table_schema = database() and table_name = ? order by column_name";
            assertEquals(jdbc.queryForList(cols, "meal_extra"), jdbc.queryForList(cols, "meal_extra_sqlcheck"));
            String idx = "select non_unique, group_concat(column_name order by seq_in_index) cols from information_schema.statistics"
                    + " where table_schema = database() and table_name = ? group by index_name, non_unique order by cols, non_unique";
            assertEquals(jdbc.queryForList(idx, "meal_extra"), jdbc.queryForList(idx, "meal_extra_sqlcheck"));
            String fk = "select delete_rule from information_schema.referential_constraints where constraint_schema = database()"
                    + " and table_name = ? and referenced_table_name = 'article'";
            assertEquals("CASCADE", jdbc.queryForObject(fk, String.class, "meal_extra"));
            assertEquals("CASCADE", jdbc.queryForObject(fk, String.class, "meal_extra_sqlcheck"));
        } finally {
            jdbc.execute("drop table if exists meal_extra_sqlcheck");
        }
    }
}
