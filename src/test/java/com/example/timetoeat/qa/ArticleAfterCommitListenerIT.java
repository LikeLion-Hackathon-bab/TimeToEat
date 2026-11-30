package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.request.CreateArticleRequest;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.meal.repository.MemberMealStatusRepository;
import com.example.timetoeat.infra.ai.AiGateway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * F81: 게시물 작성 → 커밋 → AFTER_COMMIT 리스너(AI 추론 → meal_log, 식사 상태 → member_meal_status).
 * 리스너가 부르는 REQUIRED 서비스가 이미 커밋된 트랜잭션에 참여하면 쓰기가 커밋되지 않아 두 테이블이 0행이 된다.
 * 테스트 메서드는 트랜잭션 밖에서 실제 서비스를 불러 진짜 커밋과 AFTER_COMMIT 단계를 거친다. AI 서버만 대역.
 */
// 재시도 간격을 짧게 해서 재시도가 이 시험 안에서 끝나게 한다(다음 시험으로 넘어가지 않게)
@TestPropertySource(properties = {"app.ai.outbound-key=qa-ai-key", "app.ai.food-retry-delays-millis=50,50"})
class ArticleAfterCommitListenerIT extends QaIntegrationSupport {
    @Autowired ArticleCommandService articles;
    @Autowired MemberMealStatusRepository mealStatuses;
    @Autowired com.example.timetoeat.domain.article.service.ArticleTagService tagService;
    @MockitoBean AiGateway ai;
    // 사진 내려받기는 https 공인 주소만 받으므로(ArticleImageFetcher) 시험에서는 임시 파일을 돌려주는 대역을 쓴다.
    @MockitoBean com.example.timetoeat.infra.ai.ArticleImageFetcher imageFetcher;

    @org.junit.jupiter.api.BeforeEach
    void fakeDownload() throws Exception {
        when(imageFetcher.fetch(anyString())).thenAnswer(i -> java.nio.file.Files.createTempFile("qa-img-", ".jpg"));
    }

    private CreateArticleRequest request(List<Long> tagged) {
        return CreateArticleRequest.builder()
                .imageUrl("https://cdn.example.com/articles/qa-sushi.jpg")
                // 식사 시각은 지금을 넘지 않게 저장된다(#300). 언제 돌려도 지난 시각이 되도록 00:00을 쓴다
                .mealTime(LocalTime.MIDNIGHT)
                .taggedMemberIds(tagged)
                .method(com.example.timetoeat.domain.article.entity.UploadMethod.CAMERA)
                .build();
    }

    @Test
    void articleCreationWritesMealLogAndMealStatusForAuthorAndTagged() throws Exception {
        // 태그는 대기(PENDING)로 만들어진다. 글쓴이 기록은 바로, 태그된 친구 기록은 수락한 뒤에 생긴다(#350).
        var author = member("작성자");
        var friend = member("태그친구");
        befriend(author, friend); // 태그는 친구만
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any()))
                .thenReturn(InferenceResultDto.of("01011001", "초밥", 0.93, OffsetDateTime.now(ZoneOffset.ofHours(9))));

        Long articleId = articles.createArticle(request(List.of(friend.getId())), author.getId());

        // 추론은 글 작성 응답과 떨어져 뒤에서 돈다(FoodInferenceRunner). 저장될 때까지 기다린다.
        awaitMealLogs(articleId, 1);
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=? and member_id=?",
                Integer.class, articleId, friend.getId()), "수락 전 태그된 친구 기록");
        assertEquals(0, jdbc.queryForObject("select count(*) from member_meal_status where member_id=?",
                Integer.class, friend.getId()), "수락 전 태그된 친구 밥 상태");
        Long tagId = jdbc.queryForObject("select id from article_tag where article_id=?", Long.class, articleId);
        tagService.accept(tagId, friend.getId());
        verify(ai).inferFoodSync(eq(articleId), eq(author.getId()), argThat(p -> p.endsWith(".jpg")), any());
        verify(imageFetcher).fetch("https://cdn.example.com/articles/qa-sushi.jpg");
        var logs = jdbc.queryForList("select member_id, label, code from meal_log where article_id=? order by member_id", articleId);
        assertEquals(2, logs.size(), "meal_log 행: " + logs);
        assertEquals(List.of(author.getId(), friend.getId()),
                logs.stream().map(r -> ((Number) r.get("member_id")).longValue()).toList());
        assertTrue(logs.stream().allMatch(r -> "초밥".equals(r.get("label")) && "01011001".equals(r.get("code"))));

        var expectedMealAt = LocalDateTime.of(LocalDate.now(java.time.ZoneId.of("Asia/Seoul")), LocalTime.MIDNIGHT);
        for (var m : List.of(author, friend)) {
            var rows = jdbc.queryForList("select last_meal_at, manual_fasting_since from member_meal_status where member_id=?", m.getId());
            assertEquals(1, rows.size(), "member_meal_status 행(member " + m.getId() + "): " + rows);
            assertNull(rows.get(0).get("manual_fasting_since"));
            // 시각 값은 앱 매핑으로 읽는다(JDBC 원시 읽기는 serverTimezone 변환이 섞인다)
            var saved = mealStatuses.findByMember_Id(m.getId()).orElseThrow();
            assertEquals(expectedMealAt, saved.getLastMealAt());
        }
    }

    /** 글 작성 응답은 AI 추론을 기다리지 않는다. 예전에는 추론 시간만큼 응답이 늦었다(food-ai 동시 5건이면 최대 3초). */
    @Test
    void articleCreationDoesNotWaitForInference() throws Exception {
        var author = member("작성자3");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenAnswer(i -> {
            Thread.sleep(2_000);
            return InferenceResultDto.of("01011001", "초밥", 0.93, OffsetDateTime.now(ZoneOffset.ofHours(9)));
        });

        long t0 = System.nanoTime();
        Long articleId = articles.createArticle(request(List.of()), author.getId());
        long tookMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

        assertTrue(tookMs < 1_500, "글 작성이 추론(2초)을 기다렸다: " + tookMs + "ms");
        awaitMealLogs(articleId, 1);
        assertEquals(1, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, articleId));
    }

    /** food-ai 가 음식이라고 확신하지 못하면(식별불가) 식사 기록을 남기지 않는다. */
    @Test
    void unknownFoodIsNotSaved() throws Exception {
        var author = member("작성자4");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any()))
                .thenReturn(InferenceResultDto.of("00000000", "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9))));

        Long articleId = articles.createArticle(request(List.of()), author.getId());

        verify(ai, timeout(5_000)).inferFoodSync(eq(articleId), anyLong(), anyString(), any());
        Thread.sleep(300);
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, articleId));
    }

    private void awaitMealLogs(Long articleId, int expected) throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            Integer n = jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, articleId);
            if (n != null && n >= expected) return;
            Thread.sleep(100);
        }
    }

    /** AI가 실패해도 글과 식사 상태는 남고(리스너끼리 독립), meal_log만 비어 재시도 큐로 넘어간다. */
    @Test
    void aiFailureStillCommitsMealStatus() {
        var author = member("작성자2");
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenThrow(new IllegalStateException("ai down"));

        Long articleId = articles.createArticle(request(List.of()), author.getId());

        // 첫 시도 + 재시도 2번이 모두 실패한다
        verify(ai, timeout(5_000).times(3)).inferFoodSync(eq(articleId), anyLong(), anyString(), any());
        assertEquals(1, jdbc.queryForObject("select count(*) from article where id=?", Integer.class, articleId));
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, articleId));
        assertEquals(1, jdbc.queryForObject("select count(*) from member_meal_status where member_id=? and last_meal_at is not null",
                Integer.class, author.getId()));
    }
}
