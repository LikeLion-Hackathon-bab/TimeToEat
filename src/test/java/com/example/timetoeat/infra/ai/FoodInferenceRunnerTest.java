package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.service.ArticleAiCommandService;
import com.example.timetoeat.domain.article.service.MealSuggestionService;
import com.example.timetoeat.infra.ai.retry.AiRetryProducer;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FoodInferenceRunnerTest {

    private static final String URL = "https://cdn.example.com/a.jpg";
    private static final LocalDateTime MEAL = LocalDateTime.of(2026, 12, 1, 12, 0);

    private final AiGateway ai = mock(AiGateway.class);
    private final ArticleAiCommandService save = mock(ArticleAiCommandService.class);
    private final MealSuggestionService suggestions = mock(MealSuggestionService.class);
    private final ArticleImageFetcher fetcher = mock(ArticleImageFetcher.class);
    private final AiRetryProducer producer = mock(AiRetryProducer.class);

    private FoodInferenceRunner runner(List<Long> delays) throws Exception {
        when(fetcher.fetch(anyString())).thenAnswer(i -> Files.createTempFile("food-", ".jpg"));
        return new FoodInferenceRunner(ai, save, suggestions, fetcher, Optional.of(producer), 2, delays);
    }

    private static InferenceResultDto food(String code) {
        return InferenceResultDto.of(code, "라벨", 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9)));
    }

    @Test
    void submitReturnsBeforeInferenceFinishes() throws Exception {
        var r = runner(List.of());
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch saved = new CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenAnswer(i -> {
            release.await(5, TimeUnit.SECONDS);
            return food("01011001");
        });
        doAnswer(i -> { saved.countDown(); return null; }).when(save).upsertMealLog(eq(1L), any());

        long t0 = System.nanoTime();
        r.submit(1L, 7L, URL, MEAL);
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0) < 500, "submit 은 추론을 기다리지 않는다");
        release.countDown();
        assertTrue(saved.await(5, TimeUnit.SECONDS));
    }

    @Test
    void unknownResultIsNotSavedAndTempFileIsDeleted() throws Exception {
        AtomicReference<Path> tmp = new AtomicReference<>();
        when(fetcher.fetch(anyString())).thenAnswer(i -> { Path p = Files.createTempFile("food-", ".jpg"); tmp.set(p); return p; });
        var r = new FoodInferenceRunner(ai, save, suggestions, fetcher, Optional.of(producer), 1, List.of());
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food(InferenceResultDto.UNKNOWN_CODE));

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(save, never()).upsertMealLog(anyLong(), any());
        assertFalse(Files.exists(tmp.get()), "임시 파일은 지운다");
    }

    @Test
    void transientFailureIsRetriedWithFreshDownload() throws Exception {
        var r = runner(List.of(10L, 10L));
        CountDownLatch saved = new CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any()))
                .thenThrow(new RuntimeException("timeout"))
                .thenReturn(food("01011001"));
        doAnswer(i -> { saved.countDown(); return null; }).when(save).upsertMealLog(eq(1L), any());

        r.submit(1L, 7L, URL, MEAL);

        assertTrue(saved.await(5, TimeUnit.SECONDS), "두 번째 시도에서 저장");
        verify(fetcher, times(2)).fetch(URL);
        verify(producer, never()).sendInfer(anyLong(), anyLong(), anyString(), any());
    }

    @Test
    void afterLastRetryTheUrlGoesToRetryQueue() throws Exception {
        var r = runner(List.of(10L));
        CountDownLatch queued = new CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenThrow(new RuntimeException("down"));
        doAnswer(i -> { queued.countDown(); return null; }).when(producer).sendInfer(anyLong(), anyLong(), anyString(), any());

        r.submit(1L, 7L, URL, MEAL);

        assertTrue(queued.await(5, TimeUnit.SECONDS));
        verify(producer).sendInfer(1L, 7L, URL, MEAL);
        verify(ai, times(2)).inferFoodSync(anyLong(), anyLong(), anyString(), any());
    }

    @Test
    void rejectedImageIsNotRetried() throws Exception {
        var r = new FoodInferenceRunner(ai, save, suggestions, fetcher, Optional.of(producer), 1, List.of(10L));
        when(fetcher.fetch(anyString())).thenThrow(new AiImageFiles.RejectedImageException("not allowed"));

        r.submit(1L, 7L, "http://10.0.0.1/x", MEAL);
        Thread.sleep(200);

        verify(fetcher, times(1)).fetch(anyString());
        verifyNoInteractions(ai, producer);
    }

    @Test
    void businessErrorIsNotRetried() throws Exception {
        var r = runner(List.of(10L));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        doThrow(new com.example.timetoeat.global.error.exception.CustomException(
                com.example.timetoeat.domain.article.exception.ArticleErrorCode.ARTICLE_NOT_FOUND))
                .when(save).upsertMealLog(anyLong(), any());

        r.submit(1L, 7L, URL, MEAL);
        Thread.sleep(300);

        verify(ai, times(1)).inferFoodSync(anyLong(), anyLong(), anyString(), any());
        verifyNoInteractions(producer);
    }

    @Test
    void submitAfterShutdownDoesNotThrow() throws Exception {
        var r = runner(List.of());
        r.shutdown();
        assertDoesNotThrow(() -> r.submit(1L, 7L, URL, MEAL));
    }

    @Test
    void candidatesAreKeptEvenWhenNothingIsDecided() throws Exception {
        var r = runner(List.of());
        var cands = List.of(new FoodCandidate("04017001", "된장찌개", 0.3), new FoodCandidate("01011001", "쌀밥", 0.2));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(
                InferenceResultDto.of(InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9)), cands));

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(suggestions).recordCandidates(1L, cands);
        verify(save, never()).upsertMealLog(anyLong(), any());
    }

    @Test
    void decidedFoodSavesSuggestionAndMealLog() throws Exception {
        var r = runner(List.of());
        var cands = List.of(new FoodCandidate("01011001", "라벨", 0.9));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(
                InferenceResultDto.of("01011001", "라벨", 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9)), cands));

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(suggestions).recordCandidates(1L, cands);
        verify(save).upsertMealLog(eq(1L), any());
    }

    @Test
    void reInferenceDoesNotOverwriteAuthorsChoice() throws Exception {
        var r = runner(List.of());
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        when(suggestions.recordCandidates(eq(1L), any())).thenReturn(true); // 글쓴이가 이미 고름

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(save, never()).upsertMealLog(anyLong(), any());
    }
}
