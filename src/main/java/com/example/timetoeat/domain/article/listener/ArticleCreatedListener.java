package com.example.timetoeat.domain.article.listener;

import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.event.ArticleEditedEvent;
import com.example.timetoeat.infra.ai.AiProperties;
import com.example.timetoeat.infra.ai.FoodInferenceRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.event.TransactionPhase;

@Slf4j
@Component
@RequiredArgsConstructor
public class ArticleCreatedListener {

    private final AiProperties aiProperties;
    private final FoodInferenceRunner foodInferenceRunner;

    // 트랜잭션 커밋 이후에만 실행한다. 글이 저장된 뒤에만 추론해야 meal_log 가 글을 가리킬 수 있다.
    // 사진 받기·추론·저장은 FoodInferenceRunner 가 다른 스레드에서 한다. 여기서 기다리면 글 작성 응답이
    // 추론 시간(동시 5건이면 최대 3초)만큼 늦어진다. 저장(upsertMealLog)은 그 스레드에서 자기 트랜잭션을 연다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void afterCommit(ArticleCreatedEvent e) {
        if (!aiProperties.isEnabled()) { // AI_OUTBOUND_KEY 없음: 사진 추론을 건너뛴다(재시도 큐에도 넣지 않음)
            log.info("AI disabled (no AI_OUTBOUND_KEY), skip inference. articleId={}", e.getArticleId());
            foodInferenceRunner.markSkipped(e.getArticleId());
            return;
        }
        foodInferenceRunner.submit(e.getArticleId(), e.getAuthorId(), e.getImageUrl(), e.getMealAtKst());
    }

    // 글쓴이가 사진을 바꿨다(#423). 새 사진으로 다시 인식한다. 후보 행은 고치기 트랜잭션에서 PENDING 으로 돌려 두었다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void afterPhotoChanged(ArticleEditedEvent e) {
        if (e.newImageUrl() == null) return;
        if (!aiProperties.isEnabled()) {
            log.info("AI disabled (no AI_OUTBOUND_KEY), skip inference for new photo. articleId={}", e.articleId());
            foodInferenceRunner.markSkipped(e.articleId(), e.newImageUrl());
            return;
        }
        foodInferenceRunner.submit(e.articleId(), e.authorId(), e.newImageUrl(), e.mealAtKst());
    }
}
