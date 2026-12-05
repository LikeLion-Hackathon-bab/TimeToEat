package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.entity.MealAnalysisStatus;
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
    private final MealSuggestionService suggestions = mock(MealSuggestionService.class);
    private final ArticleImageFetcher fetcher = mock(ArticleImageFetcher.class);
    private final AiRetryProducer producer = mock(AiRetryProducer.class);

    private FoodInferenceRunner runner(List<Long> delays) throws Exception {
        when(fetcher.fetch(anyString())).thenAnswer(i -> Files.createTempFile("food-", ".jpg"));
        return new FoodInferenceRunner(ai, suggestions, fetcher, Optional.of(producer), 2, delays);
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
        doAnswer(i -> { saved.countDown(); return null; }).when(suggestions).saveInference(eq(1L), any(), any());

        long t0 = System.nanoTime();
        r.submit(1L, 7L, URL, MEAL);
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0) < 500, "submit 은 추론을 기다리지 않는다");
        release.countDown();
        assertTrue(saved.await(5, TimeUnit.SECONDS));
    }

    @Test
    void unknownResultGoesToServiceAndTempFileIsDeleted() throws Exception {
        AtomicReference<Path> tmp = new AtomicReference<>();
        when(fetcher.fetch(anyString())).thenAnswer(i -> { Path p = Files.createTempFile("food-", ".jpg"); tmp.set(p); return p; });
        var r = new FoodInferenceRunner(ai, suggestions, fetcher, Optional.of(producer), 1, List.of());
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food(InferenceResultDto.UNKNOWN_CODE));

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(suggestions).saveInference(eq(1L), any(), any()); // 저장 여부는 서비스가 정한다(식별불가는 식사 기록 없음)
        assertFalse(Files.exists(tmp.get()), "임시 파일은 지운다");
    }

    @Test
    void transientFailureIsRetriedWithFreshDownload() throws Exception {
        var r = runner(List.of(10L, 10L));
        CountDownLatch saved = new CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any()))
                .thenThrow(new RuntimeException("timeout"))
                .thenReturn(food("01011001"));
        doAnswer(i -> { saved.countDown(); return null; }).when(suggestions).saveInference(eq(1L), any(), any());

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
        var r = new FoodInferenceRunner(ai, suggestions, fetcher, Optional.of(producer), 1, List.of(10L));
        when(fetcher.fetch(anyString())).thenThrow(new AiImageFiles.RejectedImageException("not allowed"));

        r.submit(1L, 7L, "http://10.0.0.1/x", MEAL);
        Thread.sleep(200);

        verify(fetcher, times(1)).fetch(anyString());
        verifyNoInteractions(ai, producer);
    }

    @Test
    void requestRejectedByAiIsNotRetriedOrQueued() throws Exception {
        var r = runner(List.of(10L, 10L));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenThrow(new AiRequestRejectedException("422"));

        r.submit(1L, 7L, URL, MEAL);
        Thread.sleep(300);

        verify(ai, times(1)).inferFoodSync(anyLong(), anyLong(), anyString(), any());
        verifyNoInteractions(producer);
        verify(suggestions, never()).saveInference(anyLong(), any(), any());
        verify(suggestions).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.FAILED)); // 화면은 기다리지 않고 직접 고르기를 보인다
    }

    @Test
    void businessErrorIsNotRetried() throws Exception {
        var r = runner(List.of(10L));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        doThrow(new com.example.timetoeat.global.error.exception.CustomException(
                com.example.timetoeat.domain.article.exception.ArticleErrorCode.ARTICLE_NOT_FOUND))
                .when(suggestions).saveInference(anyLong(), any(), any());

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
        verify(suggestions).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.FAILED)); // 종료 중이라 못 받은 작업은 실패로 남긴다
    }

    @Test
    void resultGoesToOneSaveCall() throws Exception {
        var r = runner(List.of());
        var cands = List.of(new FoodCandidate("04017001", "된장찌개", 0.3));
        var result = InferenceResultDto.of(InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0, OffsetDateTime.now(ZoneOffset.ofHours(9)), cands);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(result);

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(suggestions, times(1)).saveInference(1L, URL, result);
    }

    @Test
    void firstInsertRaceIsRetriedOnce() throws Exception {
        var r = runner(List.of());
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        when(suggestions.saveInference(eq(1L), any(), any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("uk_meal_suggestion_article"))
                .thenReturn(true);

        r.inferAndSave(1L, 7L, URL, MEAL);

        verify(suggestions, times(2)).saveInference(eq(1L), any(), any());
    }

    @Test
    void analysisStatusGoesProcessingThenServiceSaves() throws Exception {
        var r = runner(List.of());
        CountDownLatch saved = new CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        doAnswer(i -> { saved.countDown(); return true; }).when(suggestions).saveInference(eq(1L), any(), any());

        r.submit(1L, 7L, URL, MEAL);
        assertTrue(saved.await(5, TimeUnit.SECONDS));

        var order = inOrder(suggestions);
        // PENDING 행은 글 작성 트랜잭션이 만든다. 커밋 뒤 요청 스레드에서 다시 쓰지 않는다(두 번째 DB 연결)
        verify(suggestions, never()).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.PENDING));
        order.verify(suggestions).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.PROCESSING));
        order.verify(suggestions).saveInference(eq(1L), any(), any()); // SUCCEEDED 는 저장과 같은 트랜잭션
        verify(suggestions, never()).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.FAILED));
    }

    @Test
    void giveUpMarksFailedBeforeHandingToRetryQueue() throws Exception {
        var r = runner(List.of(10L));
        CountDownLatch queued = new CountDownLatch(1);
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenThrow(new RuntimeException("down"));
        doAnswer(i -> { queued.countDown(); return null; }).when(producer).sendInfer(anyLong(), anyLong(), anyString(), any());

        r.submit(1L, 7L, URL, MEAL);
        assertTrue(queued.await(5, TimeUnit.SECONDS));

        var order = inOrder(suggestions, producer);
        order.verify(suggestions).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.FAILED));
        order.verify(producer).sendInfer(1L, 7L, URL, MEAL);
        verify(suggestions, times(2)).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.PROCESSING)); // 첫 시도 + 재시도 1번
    }

    @Test
    void rejectedImageMarksFailedWithoutRetry() throws Exception {
        var r = runner(List.of(10L, 10L));
        when(fetcher.fetch(anyString())).thenThrow(new AiImageFiles.RejectedImageException("not allowed"));
        CountDownLatch failed = new CountDownLatch(1);
        doAnswer(i -> { if (i.getArgument(2) == MealAnalysisStatus.FAILED) failed.countDown(); return null; })
                .when(suggestions).markAnalysis(anyLong(), any(), any());

        r.submit(1L, 7L, URL, MEAL);
        assertTrue(failed.await(5, TimeUnit.SECONDS));
        Thread.sleep(100);
        verify(ai, never()).inferFoodSync(anyLong(), anyLong(), anyString(), any());
        verifyNoInteractions(producer);
    }

    @Test
    void statusWriteFailureDoesNotStopInference() throws Exception {
        var r = runner(List.of());
        CountDownLatch saved = new CountDownLatch(1);
        doThrow(new RuntimeException("db hiccup")).when(suggestions).markAnalysis(anyLong(), any(), any());
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        doAnswer(i -> { saved.countDown(); return true; }).when(suggestions).saveInference(eq(1L), any(), any());

        r.submit(1L, 7L, URL, MEAL);
        assertTrue(saved.await(5, TimeUnit.SECONDS));
    }

    @Test
    void firstStatusRowRaceIsRetriedOnce() throws Exception {
        var r = runner(List.of());
        doThrow(new org.springframework.dao.DataIntegrityViolationException("uk_meal_suggestion_article"))
                .doNothing().when(suggestions).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.PROCESSING));
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenReturn(food("01011001"));
        CountDownLatch saved = new CountDownLatch(1);
        doAnswer(i -> { saved.countDown(); return true; }).when(suggestions).saveInference(eq(1L), any(), any());

        r.submit(1L, 7L, URL, MEAL);
        assertTrue(saved.await(5, TimeUnit.SECONDS));
        // 후보 행이 없던 옛 글: 작업 스레드의 첫 상태 기록이 행을 만들다 겹치면 한 번 더 한다
        verify(suggestions, times(2)).markAnalysis(eq(1L), any(), eq(MealAnalysisStatus.PROCESSING));
    }
}
