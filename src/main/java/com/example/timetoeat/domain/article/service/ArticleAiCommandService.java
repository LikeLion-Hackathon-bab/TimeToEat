package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.domain.member.entity.MemberEntity;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional
public class ArticleAiCommandService {

    private final ArticleRepository articleRepository;
    private final MealLogRepository mealLogRepository;
    private final ArticleTagRepository articleTagRepository;
    private final EntityManager em;
    private final Clock clock;

    public void upsertMealLog(Long articleId, AiInferenceUpsertRequest req) {

        // 글 행을 먼저 잠근다. 태그 수락(ArticleTagService)도 같은 행을 먼저 잠가, 수락과 저장이 겹쳐도
        // 수락한 사람의 기록이 빠지지 않는다(잠금 뒤 첫 조회라 수락 결과를 본다).
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));

        Instant tsUtc = req.getTimestamp().withOffsetSameInstant(ZoneOffset.UTC).toInstant();
        // 식사 시간은 고정값(아침 09:00 등)이라 올린 시각보다 늦을 수 있다. 이미 먹은 사진이므로 올린 시각을 넘지 않게 한다.
        // 넘으면 최근 72시간(지금까지) 조회에서 빠져 "최근에 먹은 메뉴"에 안 나온다.
        Instant now = Instant.now(clock);
        if (tsUtc.isAfter(now)) {
            tsUtc = now;
        }

        // 글 작성자 + 태그된 모든 사용자
        Set<Long> targetMemberIds = new LinkedHashSet<>();
        targetMemberIds.add(article.getAuthor().getId());
        targetMemberIds.addAll(articleTagRepository.findTaggedMemberIds(articleId));

        for (Long memberId : targetMemberIds) {
            upsertOne(article, memberId, req, tsUtc);
        }
    }

    private void upsertOne(Article article, Long memberId, AiInferenceUpsertRequest req, Instant tsUtc) {
        mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), memberId)
                .ifPresentOrElse(log -> {
                    if (log.getTsUtc().isAfter(tsUtc)) return; // 더 최신이면 무시
                    boolean same = req.getCode().equals(log.getCode())
                            && req.getLabel().equals(log.getLabel())
                            && Double.compare(req.getConfidence(), log.getConfidence()) == 0
                            && tsUtc.equals(log.getTsUtc());
                    if (same) return;
                    log.update(req.getCode(), req.getLabel(), req.getConfidence(), tsUtc);
                }, () -> {
                    var memberRef = em.getReference(MemberEntity.class, memberId);
                    MealLog newLog = MealLog.builder()
                            .article(article)
                            .member(memberRef) // 태그된 사용자 각각으로 저장
                            .code(req.getCode())
                            .label(req.getLabel())
                            .confidence(req.getConfidence())
                            .tsUtc(tsUtc)
                            .build();
                    mealLogRepository.save(newLog);
                });
    }
}
