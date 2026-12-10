package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.request.CreateArticleRequest;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.infra.ai.AiGateway;
import com.example.timetoeat.infra.ai.ArticleImageFetcher;
import com.example.timetoeat.infra.ai.FoodInferenceRunner;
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
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 글 작성 → 추론(후보만 있고 decided 없음) → 글쓴이가 GET 으로 후보를 보고 PUT 으로 고르거나 "다 아니에요".
 * 후보에 없는 메뉴를 메뉴 목록에서 직접 고르기, 인식 작업 상태, revision 충돌도 본다.
 * AI 서버와 사진 내려받기만 대역이고 나머지는 실제 MySQL 에 쓴다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.ai.outbound-key=qa-ai-key", "app.ai.food-retry-delays-millis=50,50"})
class MealSuggestionIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired com.example.timetoeat.domain.article.service.ArticleTagService tagService;
    @Autowired ArticleCommandService articles;
    @Autowired FoodInferenceRunner runner;
    @Autowired com.example.timetoeat.domain.article.service.MealSuggestionService suggestionService;
    @Autowired com.example.timetoeat.domain.article.repository.MealSuggestionRepository suggestionRepository;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;
    @MockitoBean AiGateway ai;
    @MockitoBean ArticleImageFetcher imageFetcher;

    private static final List<FoodCandidate> CANDS = List.of(
            new FoodCandidate("04017001", "된장찌개", 0.42),
            new FoodCandidate("01014004", "김밥", 0.31),
            new FoodCandidate("01011001", "쌀밥", 0.2));

    @BeforeEach
    void fakeDownload() throws Exception {
        when(imageFetcher.fetch(anyString())).thenAnswer(i -> Files.createTempFile("qa-img-", ".jpg"));
    }

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long article(long authorId, List<Long> tagged) {
        long id = articles.createArticle(CreateArticleRequest.builder()
                .imageUrl("https://cdn.example.com/articles/qa-pick.jpg")
                .mealTime(LocalTime.of(0, 30))
                .taggedMemberIds(tagged)
                .method(UploadMethod.ALBUM)
                .build(), authorId);
        // 태그는 대기로 만들어진다(#350). 여기 시험은 수락된 친구 기록까지 보므로 미리 수락해 둔다.
        for (Long t : tagged) {
            Long tagId = jdbc.queryForObject("select id from article_tag where article_id=? and tagged_member_id=?", Long.class, id, t);
            tagService.accept(tagId, t);
        }
        return id;
    }

    // 글을 올리면 바로 대기(PENDING) 행이 생긴다. 후보가 저장되는 건 인식이 끝난(SUCCEEDED) 뒤다
    private void awaitSuggestion(long articleId) throws InterruptedException {
        awaitAnalysis(articleId, "SUCCEEDED");
    }

    private String body(String code) {
        return code == null ? "{\"code\":null}" : "{\"code\":\"" + code + "\"}";
    }

    @Test
    void authorPicksCandidateThenDismisses() throws Exception {
        var author = member("고르는작성자");
        var friend = member("태그친구");
        befriend(author, friend);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9)), CANDS));

        long id = article(author.getId(), List.of(friend.getId()));
        awaitSuggestion(id);
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, id),
                "decided 가 없으면 식사 기록은 남기지 않는다");

        String base = "/api/v1/articles/" + id + "/meal-suggestion";
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.current").value(nullValue()))
                .andExpect(jsonPath("$.candidates.length()").value(3))
                .andExpect(jsonPath("$.candidates[0].code").value("04017001"))
                .andExpect(jsonPath("$.candidates[0].label").value("된장찌개"))
                .andExpect(jsonPath("$.candidates[0].confidence").value(0.42));
        mvc.perform(get(base).with(as(friend.getId()))).andExpect(status().isForbidden());
        mvc.perform(put(base).with(as(friend.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body("01014004")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/articles/999999999/meal-suggestion").with(as(author.getId()))).andExpect(status().isNotFound());
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(jsonPath("$.analysis").value("SUCCEEDED"))
                .andExpect(jsonPath("$.revision").value(0));
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body("99999999")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MEAL_CANDIDATE"));

        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body("01014004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.current.code").value("01014004"))
                .andExpect(jsonPath("$.current.label").value("일반비빔밥"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.candidates.length()").value(3));
        var logs = jdbc.queryForList("select member_id, code, label, confidence from meal_log where article_id=? order by member_id", id);
        assertEquals(List.of(author.getId(), friend.getId()), logs.stream().map(r -> ((Number) r.get("member_id")).longValue()).toList());
        assertTrue(logs.stream().allMatch(r -> "01014004".equals(r.get("code")) && "일반비빔밥".equals(r.get("label"))
                && ((Number) r.get("confidence")).doubleValue() == 1.0), logs.toString());
        assertEquals(Map.of("status", "CONFIRMED", "chosen_code", "01014004"),
                jdbc.queryForMap("select status, chosen_code from meal_suggestion where article_id=?", id));

        // 다시 추론돼도(재시도 큐) 글쓴이의 선택과 기록은 그대로
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                "02011027", "자장면", 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9)), List.of(new FoodCandidate("02011027", "자장면", 0.9))));
        runner.inferAndSave(id, author.getId(), "https://cdn.example.com/articles/qa-pick.jpg", LocalDateTime.now());
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=? and code<>'01014004'", Integer.class, id));
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.candidates[0].code").value("04017001"));

        // 마음이 바뀜: 다 아니에요
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body(null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISMISSED"))
                .andExpect(jsonPath("$.current").value(nullValue()));
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, id));
        assertNull(jdbc.queryForObject("select chosen_code from meal_suggestion where article_id=?", String.class, id));

        // 글을 지우면 후보도 같이 지워진다(FK ON DELETE CASCADE)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/articles/" + id)
                .with(as(author.getId())).with(csrf())).andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_suggestion where article_id=?", Integer.class, id));
    }

    /** 음식이 안 보여 후보가 없어도 인식은 끝났다고 알리고, 글쓴이는 메뉴 목록에서 직접 고를 수 있다. */
    @Test
    void noCandidatesStillLetsAuthorPickFromMenuList() throws Exception {
        var author = member("후보없음");
        var friend = member("후보없음친구");
        befriend(author, friend);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9))));
        long id = article(author.getId(), List.of(friend.getId()));
        awaitAnalysis(id, "SUCCEEDED");

        String base = "/api/v1/articles/" + id + "/meal-suggestion";
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.analysis").value("SUCCEEDED"))
                .andExpect(jsonPath("$.candidates.length()").value(0));
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"02011027\",\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.current.code").value("02011027"))
                .andExpect(jsonPath("$.current.label").value("자장면"))
                .andExpect(jsonPath("$.revision").value(1));
        assertEquals(2, jdbc.queryForObject(
                "select count(*) from meal_log where article_id=? and code='02011027' and label='자장면' and confidence=1.0",
                Integer.class, id));

        // 다른 기기가 revision 0 을 들고 다시 보내면 409, 기록은 그대로
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":null,\"revision\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEAL_SUGGESTION_CONFLICT"));
        assertEquals(2, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, id));
        // 식별불가·숟가락 같은 코드는 고를 수 없다
        for (String bad : List.of("00000000", "spoon", "15011018")) {
            mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body(bad)))
                    .andExpect(status().isBadRequest());
        }
    }

    /** 인식 기록이 없는 글(인식 꺼짐·예전 글)은 GET 204 지만 직접 고를 수는 있다. */
    @Test
    void articleWithoutAnalysisCanStillBeFixedByHand() throws Exception {
        var author = member("기록없는글");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9))));
        long id = article(author.getId(), List.of());
        awaitAnalysis(id, "SUCCEEDED"); // 글 작성 때 돈 인식이 끝나길 기다린 뒤 행을 지워 예전 글처럼 만든다
        jdbc.update("delete from meal_suggestion where article_id=?", id);
        jdbc.update("delete from meal_log where article_id=?", id);

        String base = "/api/v1/articles/" + id + "/meal-suggestion";
        mvc.perform(get(base).with(as(author.getId()))).andExpect(status().isNoContent());
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body("04017001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis").value("SKIPPED"))
                .andExpect(jsonPath("$.current.label").value("된장찌개"));
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.current.code").value("04017001"));
    }

    /** 인식이 계속 실패하면 FAILED 로 남고, 늦게 성공하면 SUCCEEDED. 직접 고친 값은 늦은 결과가 바꾸지 않는다. */
    @Test
    void failedAnalysisIsVisibleAndLateResultKeepsManualPick() throws Exception {
        var author = member("인식실패");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenThrow(new RuntimeException("food-ai down"));
        long id = article(author.getId(), List.of());
        awaitAnalysis(id, "FAILED");

        String base = "/api/v1/articles/" + id + "/meal-suggestion";
        mvc.perform(get(base).with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis").value("FAILED"))
                .andExpect(jsonPath("$.candidates.length()").value(0));
        mvc.perform(put(base).with(as(author.getId())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body("02011027")))
                .andExpect(status().isOk());

        // 재시도 큐가 나중에 성공(decided 된장찌개)해도 직접 고른 자장면 그대로
        org.mockito.Mockito.reset(ai);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                "04017001", "된장찌개", 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9)), CANDS));
        runner.inferAndSave(id, author.getId(), "https://cdn.example.com/articles/qa-pick.jpg", LocalDateTime.now());
        assertEquals(Map.of("status", "CONFIRMED", "chosen_code", "02011027", "analysis_status", "SUCCEEDED"),
                jdbc.queryForMap("select status, chosen_code, analysis_status from meal_suggestion where article_id=?", id));
        assertEquals(List.of(Map.of("code", "02011027")), jdbc.queryForList("select code from meal_log where article_id=?", id));
        assertEquals("[]", jdbc.queryForObject("select candidates_json from meal_suggestion where article_id=?", String.class, id));
    }

    /** 글을 올리는 트랜잭션 안에서 대기(PENDING) 행이 생긴다. 인식 상태 기록은 이 행만 잠근다. */
    @Test
    void articleCreationCreatesPendingRowInSameTransaction() throws Exception {
        var author = member("대기행");
        var release = new java.util.concurrent.CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenAnswer(i -> {
            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return InferenceResultDto.of(InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9)), CANDS);
        });
        try {
            long id = article(author.getId(), List.of());
            var st = jdbc.queryForObject("select analysis_status from meal_suggestion where article_id=?", String.class, id);
            assertTrue(List.of("PENDING", "PROCESSING").contains(st), st);
            mvc.perform(get("/api/v1/articles/" + id + "/meal-suggestion").with(as(author.getId())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.candidates.length()").value(0));
            release.countDown();
            awaitAnalysis(id, "SUCCEEDED");
        } finally {
            release.countDown();
        }
    }

    /** 행이 없는 예전 글에 PUT 두 개가 동시에 와도 500 없이 둘 다 끝난다(첫 행 경합은 한 번 더 시도). */
    @Test
    void concurrentFirstPutsOnOldArticleDoNotFail() throws Exception {
        var author = member("예전글동시");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9))));
        for (int round = 0; round < 5; round++) {
            long id = article(author.getId(), List.of());
            awaitAnalysis(id, "SUCCEEDED");
            jdbc.update("delete from meal_suggestion where article_id=?", id);
            String base = "/api/v1/articles/" + id + "/meal-suggestion";
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            var start = new java.util.concurrent.CountDownLatch(1);
            try {
                java.util.concurrent.Callable<Integer> put1 = () -> { start.await(); return mvc.perform(put(base).with(as(author.getId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body("04017001"))).andReturn().getResponse().getStatus(); };
                java.util.concurrent.Callable<Integer> put2 = () -> { start.await(); return mvc.perform(put(base).with(as(author.getId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body("02011027"))).andReturn().getResponse().getStatus(); };
                var a = pool.submit(put1);
                var b = pool.submit(put2);
                start.countDown();
                assertEquals(200, a.get(20, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(200, b.get(20, java.util.concurrent.TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }
            assertEquals(1, jdbc.queryForObject("select count(*) from meal_suggestion where article_id=?", Integer.class, id));
            assertEquals(2, jdbc.queryForObject("select revision from meal_suggestion where article_id=?", Integer.class, id));
        }
    }

    private void awaitAnalysis(long articleId, String status) throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            var rows = jdbc.queryForList("select analysis_status from meal_suggestion where article_id=?", String.class, articleId);
            if (rows.contains(status)) return;
            Thread.sleep(50);
        }
        fail("analysis_status 가 " + status + " 가 되지 않았다");
    }

    private long pendingArticle(long authorId, List<Long> tagged) throws Exception {
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9)), CANDS));
        long id = article(authorId, tagged);
        awaitSuggestion(id);
        return id;
    }

    /** 기록이 없는 글에 PUT 두 개가 동시에 와도 meal_log 유일 키 위반(500) 없이 차례로 처리된다. */
    @Test
    void concurrentPutsDoNotCollideOnMealLog() throws Exception {
        var author = member("동시작성자");
        var friend = member("동시친구");
        befriend(author, friend);
        long id = pendingArticle(author.getId(), List.of(friend.getId()));

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        try {
            var a = pool.submit(() -> { start.await(); return suggestionService.choose(id, author.getId(), "01014004", null); });
            var b = pool.submit(() -> { start.await(); return suggestionService.choose(id, author.getId(), "04017001", null); });
            start.countDown();
            a.get(20, java.util.concurrent.TimeUnit.SECONDS);
            b.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        var logs = jdbc.queryForList("select member_id, code from meal_log where article_id=?", id);
        assertEquals(2, logs.size(), logs.toString());
        String chosen = jdbc.queryForObject("select chosen_code from meal_suggestion where article_id=?", String.class, id);
        assertTrue(logs.stream().allMatch(r -> chosen.equals(r.get("code"))), "기록과 선택이 같아야 한다: " + chosen + " " + logs);
    }

    /**
     * 추론 쪽이 후보 행을 잡고 있는 동안 고르기는 기다린다. 고른 뒤 늦게 끝난 추론은 선택을 PENDING 으로 되돌리지 않는다.
     */
    @Test
    void chooseWaitsForInferenceLockAndLateInferenceKeepsChoice() throws Exception {
        var author = member("잠금작성자");
        long id = pendingArticle(author.getId(), List.of());
        var tx = new org.springframework.transaction.support.TransactionTemplate(txManager);

        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var holder = pool.submit(() -> tx.executeWithoutResult(st -> {
                suggestionRepository.lockByArticleId(id).orElseThrow();
                locked.countDown();
                try { release.await(20, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }));
            assertTrue(locked.await(10, java.util.concurrent.TimeUnit.SECONDS));
            var choose = pool.submit(() -> suggestionService.choose(id, author.getId(), "01014004", null));
            Thread.sleep(700);
            assertFalse(choose.isDone(), "잠금이 풀리기 전에 고르기가 끝나면 안 된다");
            release.countDown();
            holder.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals("CONFIRMED", choose.get(20, java.util.concurrent.TimeUnit.SECONDS).status().name());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        // 고른 뒤 도착한 추론(decided 있음): 후보·상태·식사 기록 모두 그대로
        assertFalse(suggestionService.saveInference(id, InferenceResultDto.of("02011027", "자장면", 0.9,
                OffsetDateTime.now(ZoneOffset.ofHours(9)), List.of(new FoodCandidate("02011027", "자장면", 0.9)))));
        assertEquals(Map.of("status", "CONFIRMED", "chosen_code", "01014004"),
                jdbc.queryForMap("select status, chosen_code from meal_suggestion where article_id=?", id));
        assertEquals(List.of(Map.of("code", "01014004")), jdbc.queryForList("select code from meal_log where article_id=?", id));
    }

    @Test
    void junkCandidatesLeaveNoCandidates() throws Exception {
        var author = member("잡후보");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(InferenceResultDto.of(
                InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9)),
                List.of(new FoodCandidate("04017001", "된장찌개", 0.01), new FoodCandidate("01014004", "김밥", 0.0))));
        long id = article(author.getId(), List.of());
        runner.inferAndSave(id, author.getId(), "https://cdn.example.com/articles/qa-pick.jpg", LocalDateTime.now());

        mvc.perform(get("/api/v1/articles/" + id + "/meal-suggestion").with(as(author.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis").value("SUCCEEDED"))
                .andExpect(jsonPath("$.candidates.length()").value(0));
    }

    /** 운영(ddl-auto=validate)용 db/meal_suggestion.sql + meal_suggestion_manual.sql·meal_suggestion_model_version.sql·meal_suggestion_extras.sql 이 Hibernate가 만든 표와 열 모양이 같은지. */
    @Test
    void migrationMatchesTheEntityTable() throws Exception {
        String sql = Files.readString(Path.of("db/meal_suggestion.sql")).replaceAll("(?m)--.*$", "");
        String copy = sql.replace("meal_suggestion", "meal_suggestion_sqlcheck");
        jdbc.execute("drop table if exists meal_suggestion_sqlcheck");
        try {
            jdbc.execute(copy.trim().replaceAll(";\\s*$", ""));
            for (String file : List.of("db/meal_suggestion_manual.sql", "db/meal_suggestion_model_version.sql", "db/meal_suggestion_extras.sql")) {
                String manual = Files.readString(Path.of(file)).replaceAll("(?m)--.*$", "")
                        .replace("meal_suggestion", "meal_suggestion_sqlcheck");
                for (int round = 0; round < 2; round++) { // 두 번 돌려도 된다(열이 있으면 건너뜀)
                    for (String stmt : manual.split(";\\s*\\n")) {
                        if (!stmt.isBlank()) jdbc.execute(stmt.trim().replaceAll(";\\s*$", ""));
                    }
                }
            }
            String cols = "select column_name, column_type, is_nullable, extra from information_schema.columns"
                    + " where table_schema = database() and table_name = ? order by column_name";
            assertEquals(jdbc.queryForList(cols, "meal_suggestion"), jdbc.queryForList(cols, "meal_suggestion_sqlcheck"));

            String uniq = "select count(*) from information_schema.statistics where table_schema = database()"
                    + " and table_name = ? and column_name = 'article_id' and non_unique = 0";
            assertEquals(1, jdbc.queryForObject(uniq, Integer.class, "meal_suggestion"));
            assertEquals(1, jdbc.queryForObject(uniq, Integer.class, "meal_suggestion_sqlcheck"));
            String fk = "select delete_rule from information_schema.referential_constraints where constraint_schema = database()"
                    + " and table_name = ? and referenced_table_name = 'article'";
            assertEquals("CASCADE", jdbc.queryForObject(fk, String.class, "meal_suggestion"));
            assertEquals("CASCADE", jdbc.queryForObject(fk, String.class, "meal_suggestion_sqlcheck"));

            // 표가 이미 있으면 아무것도 하지 않는다(재실행 안전)
            jdbc.execute(sql.trim().replaceAll(";\\s*$", ""));
        } finally {
            jdbc.execute("drop table if exists meal_suggestion_sqlcheck");
        }
    }
}
