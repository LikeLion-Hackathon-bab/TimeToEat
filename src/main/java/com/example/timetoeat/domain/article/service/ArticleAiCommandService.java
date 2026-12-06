package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.event.MealVerifiedEvent;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.domain.member.entity.MemberEntity;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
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

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 글쓴이가 직접 고른 메뉴의 신뢰도. */
    static final double CONFIRMED_CONFIDENCE = MealLog.CONFIRMED_CONFIDENCE;

    /** 생성자를 바꾸지 않으려고 따로 받는다(시험이 생성자를 직접 쓴다). */
    private ApplicationEventPublisher events;

    @Autowired(required = false)
    void setEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

    // 글쓴이 식사 기록이 새로 생기면 알린다. 보상·챌린지가 커밋 뒤 다시 센다.
    private void verified(Article article, Long memberId) {
        Long authorId = article.getAuthor().getId();
        if (events != null && authorId.equals(memberId)) events.publishEvent(new MealVerifiedEvent(article.getId(), authorId));
    }

    public void upsertMealLog(Long articleId, AiInferenceUpsertRequest req) {

        // 글 행을 먼저 잠근다. 태그 수락(ArticleTagService)도 같은 행을 먼저 잠가, 수락과 저장이 겹쳐도
        // 수락한 사람의 기록이 빠지지 않는다(잠금 뒤 첫 조회라 수락 결과를 본다).
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));

        Instant tsUtc = notAfterNow(req.getTimestamp().withOffsetSameInstant(ZoneOffset.UTC).toInstant());

        for (Long memberId : targetMemberIds(article)) {
            upsertOne(article, memberId, req, tsUtc);
        }
    }

    /**
     * 서버가 돌린 인식 결과를 저장한다. 시각은 요청 값이 아니라 잠근 글의 끼니로 다시 정한다(올린 시각을 넘지 않게).
     * 인식이 도는 사이 글쓴이가 끼니를 고쳤으면(#423) 작업이 들고 있던 옛 시각 대신 고친 끼니로 남는다.
     */
    public void upsertInferredMealLog(Long articleId, AiInferenceUpsertRequest req) {
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        // 후보 행이 없던 글은 잠그기 전에 글을 이미 읽어 두었다(같은 엔티티가 돌아온다). 잠근 뒤 값으로 다시 읽는다.
        em.refresh(article);

        LocalDateTime mealAtKst = LocalDateTime.of(article.getMealDate(), article.getMealTime());
        LocalDateTime posted = article.getCreatedAt();
        if (posted != null && mealAtKst.isAfter(posted)) mealAtKst = posted;
        Instant tsUtc = notAfterNow(mealAtKst.atZone(KST).toInstant());

        for (Long memberId : targetMemberIds(article)) {
            upsertOne(article, memberId, req, tsUtc);
        }
    }

    /**
     * 글쓴이가 고른 메뉴로 글쓴이·태그된 사용자 기록을 맞춘다(신뢰도 1.0).
     * 시각은 기존 기록이 있으면 그대로 두고, 없으면 글의 식사 시각(추론 저장과 같은 규칙)으로 넣는다.
     */
    public void confirmMealLog(Article article, String code, String label) {
        LocalDateTime mealAtKst = LocalDateTime.of(article.getMealDate(), article.getMealTime());
        Instant defaultTs = notAfterNow(mealAtKst.atZone(KST).toInstant());

        for (Long memberId : targetMemberIds(article)) {
            mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), memberId)
                    .ifPresentOrElse(
                            log -> log.update(code, label, CONFIRMED_CONFIDENCE, log.getTsUtc()),
                            () -> {
                                mealLogRepository.save(MealLog.builder()
                                        .article(article)
                                        .member(em.getReference(MemberEntity.class, memberId))
                                        .code(code)
                                        .label(label)
                                        .confidence(CONFIRMED_CONFIDENCE)
                                        .tsUtc(defaultTs)
                                        .build());
                                verified(article, memberId);
                            });
        }
    }

    /** 이 글로 남긴 식사 기록을 모두 지운다(글쓴이가 "다 아니에요"를 골랐을 때). */
    public void deleteMealLogs(Long articleId) {
        mealLogRepository.deleteByArticle_Id(articleId);
    }

    // 식사 시간은 고정값(아침 09:00 등)이라 올린 시각보다 늦을 수 있다. 이미 먹은 사진이므로 지금을 넘지 않게 한다.
    // 넘으면 최근 72시간(지금까지) 조회에서 빠져 "최근에 먹은 메뉴"에 안 나온다.
    private Instant notAfterNow(Instant ts) {
        Instant now = Instant.now(clock);
        return ts.isAfter(now) ? now : ts;
    }

    // 글 작성자 + 태그된 모든 사용자
    private Set<Long> targetMemberIds(Article article) {
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(article.getAuthor().getId());
        ids.addAll(articleTagRepository.findTaggedMemberIds(article.getId()));
        return ids;
    }

    private void upsertOne(Article article, Long memberId, AiInferenceUpsertRequest req, Instant tsUtc) {
        // 외부에서 온 추정값도 확인된 기록(1.0)과 섞이지 않게 자른다
        double conf = MealLog.inferredConfidence(req.getConfidence());
        mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), memberId)
                .ifPresentOrElse(log -> {
                    if (log.getTsUtc().isAfter(tsUtc)) return; // 더 최신이면 무시
                    boolean same = req.getCode().equals(log.getCode())
                            && req.getLabel().equals(log.getLabel())
                            && Double.compare(conf, log.getConfidence()) == 0
                            && tsUtc.equals(log.getTsUtc());
                    if (same) return;
                    log.update(req.getCode(), req.getLabel(), conf, tsUtc);
                }, () -> {
                    var memberRef = em.getReference(MemberEntity.class, memberId);
                    MealLog newLog = MealLog.builder()
                            .article(article)
                            .member(memberRef) // 태그된 사용자 각각으로 저장
                            .code(req.getCode())
                            .label(req.getLabel())
                            .confidence(conf)
                            .tsUtc(tsUtc)
                            .build();
                    mealLogRepository.save(newLog);
                    verified(article, memberId);
                });
    }
}
