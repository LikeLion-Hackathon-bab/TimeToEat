package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.article.entity.MealAnalysisStatus;
import com.example.timetoeat.domain.article.service.MealSuggestionService;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.infra.ai.retry.AiRetryProducer;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 게시물 사진 → food-ai 추론 → 식사 기록 저장을 글쓰기 요청 밖에서 돌린다.
 * <ul>
 *   <li>예전에는 AFTER_COMMIT 리스너가 요청 스레드에서 사진을 받고 추론까지 기다려, 글 작성 응답이 그만큼 늦었다.</li>
 *   <li>동시 추론 수를 foodConcurrency 로 묶는다. food-ai 는 CPU 추론이라 한꺼번에 몰리면 전부 느려진다.</li>
 *   <li>실패하면 같은 주소로 사진을 다시 받아 몇 번 더 해 본다. 재시도 큐가 켜져 있으면 마지막에 주소를 넣는다
 *       (예전에는 이미 지운 임시 파일 경로를 넣어 재시도가 항상 실패했다).</li>
 *   <li>작업 상태를 meal_suggestion.analysis_status 에 남긴다: 받으면 PENDING, 보내면 PROCESSING,
 *       끝나면 SUCCEEDED(saveInference), 다시 해도 안 되면 FAILED. 글쓴이 화면이 이 값을 보고 기다리거나 직접 고르게 한다.</li>
 * </ul>
 */
@Slf4j
@Component
public class FoodInferenceRunner {

    /** 대기 작업이 이보다 많으면 받지 않는다(메모리 보호). */
    static final int MAX_PENDING = 200;

    private final AiGateway aiGateway;
    private final MealSuggestionService mealSuggestionService;
    private final ArticleImageFetcher imageFetcher;
    private final Optional<AiRetryProducer> aiRetryProducer;
    private final ScheduledThreadPoolExecutor executor;
    /** 첫 시도 뒤 재시도 간격(app.ai.food-retry-delays-millis, 기본 5초·30초). 컨테이너 재시작·일시 과부하를 넘길 정도. */
    private final List<Long> retryDelays;

    @org.springframework.beans.factory.annotation.Autowired
    public FoodInferenceRunner(AiGateway aiGateway,
                               MealSuggestionService mealSuggestionService,
                               ArticleImageFetcher imageFetcher,
                               Optional<AiRetryProducer> aiRetryProducer,
                               AiProperties props,
                               @org.springframework.beans.factory.annotation.Value("${app.ai.food-retry-delays-millis:5000,30000}") List<Long> retryDelays) {
        this(aiGateway, mealSuggestionService, imageFetcher, aiRetryProducer, props.getFoodConcurrency(), retryDelays);
    }

    FoodInferenceRunner(AiGateway aiGateway,
                        MealSuggestionService mealSuggestionService,
                        ArticleImageFetcher imageFetcher,
                        Optional<AiRetryProducer> aiRetryProducer,
                        int concurrency,
                        List<Long> retryDelays) {
        this.aiGateway = aiGateway;
        this.mealSuggestionService = mealSuggestionService;
        this.imageFetcher = imageFetcher;
        this.aiRetryProducer = aiRetryProducer;
        this.retryDelays = retryDelays;
        AtomicInteger n = new AtomicInteger();
        this.executor = new ScheduledThreadPoolExecutor(concurrency, r -> {
            Thread t = new Thread(r, "food-ai-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        this.executor.setRemoveOnCancelPolicy(true);
        // 종료할 때 남은 재시도(5초·30초 뒤)를 돌리지 않는다. DB 연결이 이미 닫혔을 수 있다.
        this.executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    /** 바로 돌아온다. 추론과 저장은 뒤에서 한다. */
    public void submit(Long articleId, Long authorId, String imageUrl, LocalDateTime mealAtKst) {
        if (imageUrl == null || imageUrl.isBlank()) {
            log.warn("No image to infer. articleId={}", articleId);
            return;
        }
        // PENDING 행은 글 작성·사진 고치기 트랜잭션이 이미 만들었다. 여기서 다시 쓰면 커밋 뒤 요청 스레드가
        // 글 작성 연결을 쥔 채 두 번째 DB 연결을 빌린다(연결 풀 교착 위험). 그래서 쓰지 않는다.
        if (executor.getQueue().size() >= MAX_PENDING) {
            log.warn("food-ai queue full ({}), hand over to retry queue if enabled. articleId={}", MAX_PENDING, articleId);
            // 재시도 큐가 있으면 거기서 처리되니 PENDING 그대로, 없으면 여기서 끝이다
            aiRetryProducer.ifPresentOrElse(p -> p.sendInfer(articleId, authorId, imageUrl, mealAtKst),
                    () -> mark(articleId, imageUrl, MealAnalysisStatus.FAILED));
            return;
        }
        try {
            executor.execute(() -> attempt(articleId, authorId, imageUrl, mealAtKst, 0));
        } catch (RejectedExecutionException ex) { // 서버 종료 중
            log.warn("food-ai runner is shutting down, skip. articleId={}", articleId);
            mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
        }
    }

    private void attempt(Long articleId, Long authorId, String imageUrl, LocalDateTime mealAtKst, int tried) {
        try {
            mark(articleId, imageUrl, MealAnalysisStatus.PROCESSING);
            AiCallLog.withAttempt(tried + 1, () -> {
                inferAndSave(articleId, authorId, imageUrl, mealAtKst);
                return null;
            });
        } catch (AiImageFiles.RejectedImageException ex) {
            // 다시 해도 같은 결과라 재시도하지 않는다.
            log.warn("AI inference skipped, image rejected. articleId={}, reason={}", articleId, ex.getMessage());
            mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
        } catch (AiRequestRejectedException ex) {
            // food-ai 가 요청을 거절했다(4xx). 다시 보내도 같아 재시도하지 않고 큐에도 넣지 않는다.
            log.warn("AI inference rejected, no retry. articleId={}, reason={}", articleId, ex.getMessage());
            mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
        } catch (AiProperties.AiDisabledException ex) {
            log.info("AI disabled, skip inference. articleId={}", articleId);
            mark(articleId, imageUrl, MealAnalysisStatus.SKIPPED);
        } catch (CustomException ex) {
            // 글이 그 사이 지워진 경우 등 업무 오류. 다시 해도 같다.
            log.info("AI inference result not saved. articleId={}, reason={}", articleId, ex.getMessage());
            mark(articleId, imageUrl, MealAnalysisStatus.FAILED); // 글이 지워졌으면 행도 없어 아무 일도 없다
        } catch (Exception ex) {
            if (tried < retryDelays.size()) {
                long delay = retryDelays.get(tried);
                // 예외 메시지에는 food-ai 내부 주소가 들어 있어 짧은 이유만 남긴다(AiFailureReason)
                log.warn("AI inference failed (try {}), retry in {}ms. articleId={} reason={}", tried + 1, delay, articleId, AiFailureReason.of(ex));
                try {
                    executor.schedule(() -> attempt(articleId, authorId, imageUrl, mealAtKst, tried + 1), delay, TimeUnit.MILLISECONDS);
                } catch (RejectedExecutionException shuttingDown) {
                    log.warn("food-ai runner is shutting down, drop retry. articleId={}", articleId);
                    mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
                }
            } else {
                log.warn("AI inference failed {} times, give up here. articleId={} reason={}", tried + 1, articleId, AiFailureReason.of(ex));
                log.debug("AI inference last failure. articleId={}", articleId, ex);
                // 재시도 큐가 있어도 지금은 실패로 보인다. 큐에서 성공하면 SUCCEEDED 로 바뀐다
                mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
                aiRetryProducer.ifPresent(p -> p.sendInfer(articleId, authorId, imageUrl, mealAtKst));
            }
        }
    }

    /**
     * 사진을 내려받아 추론하고, 음식으로 판정됐을 때만 식사 기록을 남긴다. 임시 파일은 항상 지운다.
     * 후보가 있으면 decided 가 없어도 글쓴이가 고를 수 있게 남긴다. 후보와 식사 기록은 한 트랜잭션에 저장한다
     * (MealSuggestionService.saveInference). 글쓴이가 이미 고르거나 거절한 글이면 식사 기록도 덮어쓰지 않는다.
     * 재시도 큐 소비자도 이 메서드를 쓴다.
     */
    public void inferAndSave(Long articleId, Long authorId, String imageUrl, LocalDateTime mealAtKst) throws Exception {
        Path image = imageFetcher.fetch(imageUrl);
        try {
            var result = aiGateway.inferFoodSync(articleId, authorId, image.toString(), mealAtKst);
            if (result == null) { // 응답 본문이 없음. 다시 해도 같을 가능성이 커서 실패로 둔다
                mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
                return;
            }
            boolean saved;
            try {
                saved = mealSuggestionService.saveInference(articleId, imageUrl, result);
            } catch (DataIntegrityViolationException | CannotAcquireLockException firstInsertRace) {
                // 같은 글의 추론 두 개가 처음 후보 행을 동시에 넣으려 했다. MySQL 은 행이 없을 때 FOR UPDATE 가 간격 잠금을 잡아
                // 유일 키 위반보다 교착(CannotAcquireLockException)으로 끝나는 일이 많다. 이제 행이 있으니 잠그고 다시 한다.
                log.info("meal_suggestion insert raced, retry under lock. articleId={}", articleId);
                saved = mealSuggestionService.saveInference(articleId, imageUrl, result);
            }
            if (!saved) {
                log.info("Nothing saved (no sure food, no candidates, or author already chose). articleId={}", articleId);
            }
        } finally {
            try {
                Files.deleteIfExists(image);
            } catch (Exception ignore) {
                log.debug("temp image delete failed: {}", image);
            }
        }
    }

    /** 재시도 큐에서 처음 다시 할 때의 시도 번호(ai_call attempt). 여기서 한 시도(1 + 재시도 수) 다음이다. */
    public int firstQueueAttempt() {
        return retryDelays.size() + 2;
    }

    /** 인식이 꺼져 있어 돌리지 않은 글. */
    public void markSkipped(Long articleId) {
        mark(articleId, null, MealAnalysisStatus.SKIPPED);
    }

    /** 사진을 바꾼 글인데 인식이 꺼져 있을 때. 그사이 또 바꿨으면 옛 주소라 바꾸지 않는다. */
    public void markSkipped(Long articleId, String imageUrl) {
        mark(articleId, imageUrl, MealAnalysisStatus.SKIPPED);
    }

    /** 재시도 큐가 메시지를 버릴 때(다시 해도 같은 오류). imageUrl 이 지금 사진이 아니면 바꾸지 않는다. */
    public void markFailed(Long articleId, String imageUrl) {
        mark(articleId, imageUrl, MealAnalysisStatus.FAILED);
    }

    /**
     * 작업 상태를 남긴다. 상태 기록이 실패해도 인식은 계속한다(화면이 기다리는 시간만 길어진다).
     * 같은 글의 첫 행을 동시에 넣다 겹치면 한 번 더 한다.
     * imageUrl 은 이 작업이 인식하는 사진. 글쓴이가 그사이 사진을 바꿨으면(#423) 옛 작업이라 상태를 쓰지 않는다.
     */
    private void mark(Long articleId, String imageUrl, MealAnalysisStatus status) {
        try {
            try {
                mealSuggestionService.markAnalysis(articleId, imageUrl, status);
            } catch (DataIntegrityViolationException | CannotAcquireLockException firstInsertRace) {
                mealSuggestionService.markAnalysis(articleId, imageUrl, status);
            }
        } catch (Exception ex) {
            log.warn("meal analysis status not saved. articleId={}, status={}, msg={}", articleId, status, ex.toString());
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
