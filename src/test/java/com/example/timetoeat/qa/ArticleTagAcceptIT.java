package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.service.ArticleAiCommandService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 태그 수락·거절·해제(#350). 태그는 대기(PENDING)로 만들고, 수락해야 태그된 사람의 식사 기록·밥 상태·
 * 함께한 친구 목록·태그된 사진에 들어간다. 끝난 태그는 늦게 수락해도 받지 않는다.
 */
@AutoConfigureMockMvc
class ArticleTagAcceptIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleAiCommandService ai;
    @Autowired com.example.timetoeat.domain.article.service.MealSuggestionService suggestions;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;
    org.springframework.transaction.support.TransactionTemplate tx;

    @org.junit.jupiter.api.BeforeEach
    void txTemplate() { tx = new org.springframework.transaction.support.TransactionTemplate(txManager); }

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long create(long author, long... tagged) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (long t : tagged) ids.append(ids.isEmpty() ? "" : ",").append(t);
        String location = mvc.perform(post("/api/v1/articles").with(as(author)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/a.png\",\"mealTime\":\"00:00:01\",\"method\":\"CAMERA\","
                                + "\"taggedMemberIds\":[" + ids + "]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private long tagId(long articleId, long memberId) {
        return jdbc.queryForObject("select id from article_tag where article_id=? and tagged_member_id=?",
                Long.class, articleId, memberId);
    }

    private String tagStatus(long tagId) {
        return jdbc.queryForObject("select status from article_tag where id=?", String.class, tagId);
    }

    private int mealLogs(long articleId, long memberId) {
        return jdbc.queryForObject("select count(*) from meal_log where article_id=? and member_id=?",
                Integer.class, articleId, memberId);
    }

    private void aiSaved(long articleId, String code) {
        ai.upsertMealLog(articleId, AiInferenceUpsertRequest.builder()
                .code(code).label(code + " 메뉴").confidence(0.9).timestamp(OffsetDateTime.now().minusMinutes(1)).build());
    }

    private Integer mealStatusRows(long memberId) {
        return jdbc.queryForObject("select count(*) from member_meal_status where member_id=? and last_meal_at is not null",
                Integer.class, memberId);
    }

    /** TC-D027: 대기 중에는 기록에 없고, 수락하면 글쓴이와 같은 음식으로 한 번 들어간다. */
    @Test
    void pendingTagIsNotCountedUntilAccepted() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        assertEquals("PENDING", tagStatus(tag));
        aiSaved(article, "K01");

        // 대기 중: B 기록·밥 상태·함께한 친구·태그된 사진에 없음
        assertEquals(1, mealLogs(article, a.getId()));
        assertEquals(0, mealLogs(article, b.getId()));
        assertEquals(0, mealStatusRows(b.getId()));
        mvc.perform(get("/api/v1/articles/meals/recent").with(as(b.getId())))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("K01"))));
        mvc.perform(get("/api/v1/articles/" + article).with(as(a.getId())))
                .andExpect(jsonPath("$.taggedMemberIds", hasSize(0)));
        // 마이페이지 통계·태그된 글 목록에도 아직 없다
        mvc.perform(get("/api/v1/members/me/statistics").with(as(b.getId())))
                .andExpect(jsonPath("$.data.taggedCount").value(0));
        mvc.perform(get("/api/v1/members/me/statistics").with(as(a.getId())))
                .andExpect(jsonPath("$.data.togetherCount").value(0));
        mvc.perform(get("/api/v1/members/me/articles").param("type", "tagged").with(as(b.getId())))
                .andExpect(jsonPath("$.data.totalElements").value(0));
        // 글쓴이는 대기 태그를 보고, B는 자기 태그를 본다
        mvc.perform(get("/api/v1/articles/" + article + "/tags").with(as(a.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tagId").value(tag))
                .andExpect(jsonPath("$[0].memberId").value(b.getId()))
                .andExpect(jsonPath("$[0].status").value("PENDING"));
        mvc.perform(get("/api/v1/articles/" + article + "/tags").with(as(b.getId())))
                .andExpect(jsonPath("$[0].status").value("PENDING"));

        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        // 두 번 눌러도 그대로
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertEquals(1, mealLogs(article, a.getId()));
        assertEquals(1, mealLogs(article, b.getId()));
        assertEquals("K01", jdbc.queryForObject("select code from meal_log where article_id=? and member_id=?",
                String.class, article, b.getId()));
        assertEquals(1, mealStatusRows(b.getId()));
        mvc.perform(get("/api/v1/articles/meals/recent").with(as(b.getId())))
                .andExpect(content().string(containsString("K01")));
        mvc.perform(get("/api/v1/articles/" + article).with(as(a.getId())))
                .andExpect(jsonPath("$.taggedMemberIds[0]").value(b.getId()));

        mvc.perform(get("/api/v1/members/me/statistics").with(as(b.getId())))
                .andExpect(jsonPath("$.data.taggedCount").value(1));
        mvc.perform(get("/api/v1/members/me/statistics").with(as(a.getId())))
                .andExpect(jsonPath("$.data.togetherCount").value(1));
        mvc.perform(get("/api/v1/members/me/articles").param("type", "tagged").with(as(b.getId())))
                .andExpect(jsonPath("$.data.totalElements").value(1));

        // AI 가 다시 저장해도 B 기록은 한 줄
        aiSaved(article, "K01");
        assertEquals(1, mealLogs(article, b.getId()));
    }

    /** 수락이 AI 인식보다 먼저면, AI 저장이 수락된 사람 기록도 만든다. */
    @Test
    void acceptBeforeAiStillCreatesLog() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk());
        assertEquals(0, mealLogs(article, b.getId()));
        aiSaved(article, "J02");
        assertEquals(1, mealLogs(article, b.getId()));
    }

    /**
     * 수락이 AI 저장 잠금을 기다리는 사이 AI 저장이 글쓴이 기록을 커밋해도, 수락한 사람 기록이 생긴다.
     * 반복 읽기 스냅숏이 잠금 전에 고정되면 글쓴이 기록을 못 보고 복사를 건너뛰었다(리뷰 지적).
     */
    @Test
    void acceptWaitingOnAiUpsertStillCopiesLog() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        CountDownLatch aiHolding = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> aiTx = pool.submit(() -> tx.executeWithoutResult(s -> {
                aiSaved(article, "K01"); // 글 행 잠금 + 글쓴이 기록
                aiHolding.countDown();
                try { release.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }));
            assertTrue(aiHolding.await(30, TimeUnit.SECONDS));
            Future<Integer> accept = pool.submit(() -> mvc.perform(post("/api/v1/article-tags/" + tag + "/accept")
                    .with(as(b.getId())).with(csrf())).andReturn().getResponse().getStatus());
            Thread.sleep(700); // 수락이 첫 조회를 마치고 글 행 잠금을 기다리게 둔다
            assertFalse(accept.isDone(), "수락이 AI 저장 잠금을 기다려야 한다");
            release.countDown();
            aiTx.get(30, TimeUnit.SECONDS);
            assertEquals(200, accept.get(30, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertEquals("ACCEPTED", tagStatus(tag));
        assertEquals(1, mealLogs(article, b.getId()), "수락됐는데 기록이 없다");
    }

    /**
     * 첫 AI 저장(후보 행 없음)이 글을 평범하게 읽은 뒤 글 행 잠금을 기다리는 사이 수락이 끝나도,
     * AI 저장이 수락된 사람 기록을 만든다. 반복 읽기라면 잠금 전 조회로 스냅숏이 고정돼 대기로 보였다(재리뷰 지적).
     */
    @Test
    void firstInferenceWaitingOnAcceptStillLogsAcceptedMember() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        var result = com.example.timetoeat.domain.article.dto.ai.InferenceResultDto.of("11015001", "잡채", 0.9,
                OffsetDateTime.now().minusMinutes(1),
                List.of(new com.example.timetoeat.domain.article.dto.ai.FoodCandidate("11015001", "잡채", 0.9)));
        CountDownLatch acceptHolding = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 수락 쪽: 글 행을 잠근 채 버틴다
            Future<?> acceptTx = pool.submit(() -> tx.executeWithoutResult(s -> {
                jdbc.queryForObject("select id from article where id=? for update", Long.class, article);
                acceptHolding.countDown();
                try { release.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
                jdbc.update("update article_tag set status='ACCEPTED', responded_at=now(6) where id=?", tag);
            }));
            assertTrue(acceptHolding.await(30, TimeUnit.SECONDS));
            // 인식 작업(FoodInferenceRunner)이 부르는 그대로 사진 주소를 넘긴다. 이 경로는 잠근 뒤 사진을 평범하게
            // 읽으므로(#423 옛 사진 확인), 읽기 확정이 빠지면 여기서 스냅숏이 고정돼 수락을 못 본다(재리뷰 지적).
            String imageUrl = jdbc.queryForObject("select image_url from article where id=?", String.class, article);
            Future<Boolean> infer = pool.submit(() -> suggestions.saveInference(article, imageUrl, result));
            Thread.sleep(700); // AI 저장이 후보 행을 넣고 글 행 잠금을 기다리게 둔다
            assertFalse(infer.isDone(), "AI 저장이 글 행 잠금을 기다려야 한다");
            release.countDown();
            acceptTx.get(30, TimeUnit.SECONDS);
            assertTrue(infer.get(30, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertEquals(1, mealLogs(article, a.getId()));
        assertEquals(1, mealLogs(article, b.getId()), "수락됐는데 AI 저장이 기록을 안 만들었다");
    }

    /** TC-D028·E2E-07-E01: 거절하면 끝. 늦은 수락은 409, AI 저장도 B 기록을 만들지 않는다. */
    @Test
    void rejectedTagStaysClosed() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());

        mvc.perform(post("/api/v1/article-tags/" + tag + "/reject").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DECLINED"));
        mvc.perform(post("/api/v1/article-tags/" + tag + "/reject").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TAG_CLOSED"));
        aiSaved(article, "K01");
        assertEquals(0, mealLogs(article, b.getId()));
        assertEquals("DECLINED", tagStatus(tag));
        // 글쓴이 목록에는 남고(상태 표시), 다른 친구에게는 안 보인다
        MemberEntity c = member("다른친구");
        befriend(a, c);
        mvc.perform(get("/api/v1/articles/" + article + "/tags").with(as(c.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    /** E2E-07-E01: 글쓴이가 태그를 빼면 늦은 수락도 409. */
    @Test
    void authorWithdrawClosesTag() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        mvc.perform(delete("/api/v1/article-tags/" + tag).with(as(a.getId())).with(csrf()))
                .andExpect(status().isNoContent());
        assertEquals("WITHDRAWN", tagStatus(tag));
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isConflict());
    }

    /** TC-D029: 수락한 뒤 스스로 풀면 이 글로 생긴 B 기록만 지운다(다른 글 기록은 그대로). */
    @Test
    void removeAfterAcceptDeletesOnlyThisArticlesLog() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long own = create(b.getId());
        aiSaved(article, "K01");
        aiSaved(own, "K01");
        long tag = tagId(article, b.getId());
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk());
        assertEquals(1, mealLogs(article, b.getId()));

        mvc.perform(delete("/api/v1/article-tags/" + tag).with(as(b.getId())).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/article-tags/" + tag).with(as(b.getId())).with(csrf()))
                .andExpect(status().isNoContent());
        assertEquals("REMOVED", tagStatus(tag));
        assertEquals(0, mealLogs(article, b.getId()));
        assertEquals(1, mealLogs(own, b.getId()));
        assertEquals(1, mealLogs(article, a.getId()));
        mvc.perform(get("/api/v1/articles/" + article).with(as(a.getId())))
                .andExpect(jsonPath("$.taggedMemberIds", hasSize(0)));
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isConflict());
        aiSaved(article, "K01");
        assertEquals(0, mealLogs(article, b.getId()));
    }

    /** E2E-07-E03: 다른 회원은 남의 태그를 수락·거절·해제할 수 없고, B 데이터는 그대로. */
    @Test
    void othersCannotTouchTheTag() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구"), c = member("남");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(c.getId())).with(csrf()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TAG_NOT_FOUND"));
        mvc.perform(post("/api/v1/article-tags/" + tag + "/reject").with(as(c.getId())).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/article-tags/" + tag).with(as(c.getId())).with(csrf()))
                .andExpect(status().isNotFound());
        // 글쓴이도 남 대신 수락할 수는 없다
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(a.getId())).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + article + "/tags").with(as(c.getId())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/article-tags/999999999/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isNotFound());
        assertEquals("PENDING", tagStatus(tag));
    }

    /** E2E-07-E05: 글 삭제와 수락이 겹쳐도 지운 글의 B 기록이 남지 않는다. */
    @Test
    void deleteAndAcceptRaceEndsConsistent() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 8; i++) {
                long article = create(a.getId(), b.getId());
                aiSaved(article, "K01");
                long tag = tagId(article, b.getId());
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Integer>> fs = new ArrayList<>();
                fs.add(pool.submit(() -> { go.await();
                    return mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                            .andReturn().getResponse().getStatus(); }));
                fs.add(pool.submit(() -> { go.await();
                    return mvc.perform(delete("/api/v1/articles/" + article).with(as(a.getId())).with(csrf()))
                            .andReturn().getResponse().getStatus(); }));
                go.countDown();
                int accept = fs.get(0).get(30, TimeUnit.SECONDS);
                int del = fs.get(1).get(30, TimeUnit.SECONDS);
                assertEquals(204, del);
                assertTrue(accept == 200 || accept == 404, "accept=" + accept);
                assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, article));
                assertEquals(0, jdbc.queryForObject("select count(*) from article_tag where article_id=?", Integer.class, article));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** 태그한 뒤 친구가 아니게 되면 수락을 받지 않는다. */
    @Test
    void acceptRequiresStillFriends() throws Exception {
        MemberEntity a = member("글쓴이"), b = member("태그된친구");
        befriend(a, b);
        long article = create(a.getId(), b.getId());
        long tag = tagId(article, b.getId());
        jdbc.update("delete from referral_code where inviter_id=? and used_by_id=?", a.getId(), b.getId());
        // 대기 중인 태그로는 친구가 아니어도 글을 열어 볼 수 있다(수락·거절하려면 봐야 함)
        mvc.perform(get("/api/v1/articles/" + article).with(as(b.getId()))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/article-tags/" + tag + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TAG_NO_LONGER_FRIEND"));
        // 거절·해제는 친구가 아니어도 된다
        mvc.perform(delete("/api/v1/article-tags/" + tag).with(as(b.getId())).with(csrf()))
                .andExpect(status().isNoContent());
        assertEquals("DECLINED", tagStatus(tag));
        // 끝난 태그로는 더 열 수 없다
        mvc.perform(get("/api/v1/articles/" + article).with(as(b.getId()))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + article + "/tags").with(as(b.getId()))).andExpect(status().isNotFound());
    }

    /** 운영(ddl-auto=validate)용 db/article_tag_status.sql 이 엔티티 열과 같은 모양이고, 다시 돌려도 된다. */
    @Test
    void migrationMatchesTheEntityColumns() throws Exception {
        Map<String, Object> col = jdbc.queryForMap("select data_type, character_maximum_length len, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = 'article_tag' and column_name = 'status'");
        assertEquals("varchar", col.get("data_type").toString().toLowerCase());
        assertEquals(16L, ((Number) col.get("len")).longValue());
        assertEquals("NO", col.get("is_nullable"));
        Map<String, Object> at = jdbc.queryForMap("select data_type, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = 'article_tag' and column_name = 'responded_at'");
        assertEquals("datetime", at.get("data_type").toString().toLowerCase());
        assertEquals("YES", at.get("is_nullable"));

        String sql = Files.readString(Path.of("db/article_tag_status.sql"));
        assertTrue(sql.contains("ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''ACCEPTED''"));
        assertTrue(sql.contains("ADD COLUMN responded_at DATETIME(6) NULL"));
        // 열이 이미 있으면 아무것도 하지 않는다(재실행 안전)
        // SET @변수는 연결마다 따로라 한 연결에서 차례로 돌린다
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) con -> {
            try (var st = con.createStatement()) {
                for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";")) {
                    if (!stmt.isBlank()) st.execute(stmt.trim());
                }
            }
            return null;
        });
    }
}
