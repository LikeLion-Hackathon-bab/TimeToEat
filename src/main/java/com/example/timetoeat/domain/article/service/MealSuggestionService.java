package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.dto.response.MealSuggestionResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealSuggestion;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.MealSuggestionRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** 사진 인식 상위 후보를 남기고, 글쓴이가 그중 하나를 고르거나 모두 아니라고 하게 한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class MealSuggestionService {

    private final ArticleRepository articleRepository;
    private final MealSuggestionRepository suggestionRepository;
    private final MealLogRepository mealLogRepository;
    private final ArticleAiCommandService mealLogService;

    /**
     * 추론 뒤에 부른다. 후보가 있으면 PENDING 으로 저장하거나 덮어쓴다.
     * 글쓴이가 이미 고르거나 거절했으면 아무것도 바꾸지 않고 true 를 돌려준다. 이때 호출부는 식사 기록도 덮어쓰지 않는다.
     */
    public boolean recordCandidates(Long articleId, List<FoodCandidate> candidates) {
        Optional<MealSuggestion> existing = suggestionRepository.findByArticle_Id(articleId);
        if (existing.isPresent() && existing.get().isSettledByAuthor()) {
            return true;
        }
        if (candidates == null || candidates.isEmpty()) {
            return false;
        }
        if (existing.isPresent()) {
            existing.get().refreshCandidates(candidates);
        } else {
            Article article = articleRepository.findById(articleId)
                    .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
            suggestionRepository.save(MealSuggestion.pending(article, candidates));
        }
        return false;
    }

    /**
     * 추론 결과를 한 트랜잭션에 저장한다: 후보(PENDING) + decided 가 있으면 식사 기록.
     * 먼저 이 글의 후보 행을 잠가, 글쓴이의 고르기(choose)와 섞이지 않게 한다.
     * 글쓴이가 이미 고르거나 거절했으면 후보도 식사 기록도 바꾸지 않는다.
     * 처음 저장이 동시에 겹치면 유일 키 위반(DataIntegrityViolationException)이 난다. 호출부가 한 번 더 부르면 된다.
     *
     * @return 무엇이든 저장했으면 true
     */
    public boolean saveInference(Long articleId, InferenceResultDto result) {
        Optional<MealSuggestion> existing = suggestionRepository.lockByArticleId(articleId);
        if (existing.isPresent() && existing.get().isSettledByAuthor()) {
            return false;
        }
        List<FoodCandidate> candidates = result.getCandidates();
        boolean saved = false;
        if (candidates != null && !candidates.isEmpty()) {
            if (existing.isPresent()) {
                existing.get().refreshCandidates(candidates);
            } else {
                Article article = articleRepository.findById(articleId)
                        .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
                suggestionRepository.saveAndFlush(MealSuggestion.pending(article, candidates));
            }
            saved = true;
        }
        if (result.isFood()) {
            mealLogService.upsertMealLog(articleId, AiInferenceUpsertRequest.from(result));
            saved = true;
        }
        return saved;
    }

    /** 글쓴이만 본다. 후보가 없으면 빈 값(204). */
    @Transactional(readOnly = true)
    public Optional<MealSuggestionResponse> get(Long articleId, Long meId) {
        Article article = authoredArticle(articleId, meId);
        return suggestionRepository.findByArticle_Id(articleId)
                .map(s -> new MealSuggestionResponse(s.getStatus(), currentOf(article), s.getCandidates()));
    }

    /**
     * code 가 후보에 있으면 글쓴이·태그된 사용자 기록을 그 메뉴로 맞추고 CONFIRMED.
     * code 가 null 이면 이 글의 기록을 모두 지우고 DISMISSED. 이미 고른 뒤에도 다시 고를 수 있다.
     */
    public MealSuggestionResponse choose(Long articleId, Long meId, String code) {
        // 첫 문장으로 잠근다. 같은 글에 PUT 두 개가 겹쳐도 차례로 돌아 meal_log 를 두 번 넣지 않는다
        Optional<MealSuggestion> locked = suggestionRepository.lockByArticleId(articleId);
        Article article = authoredArticle(articleId, meId);
        MealSuggestion suggestion = locked
                .orElseThrow(() -> new CustomException(ArticleErrorCode.MEAL_SUGGESTION_NOT_FOUND));

        if (code == null) {
            mealLogService.deleteMealLogs(articleId);
            suggestion.dismiss();
            return new MealSuggestionResponse(suggestion.getStatus(), null, suggestion.getCandidates());
        }

        FoodCandidate picked = suggestion.findCandidate(code)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.INVALID_MEAL_CANDIDATE));
        mealLogService.confirmMealLog(article, picked.code(), picked.label());
        suggestion.confirm(picked.code());
        return new MealSuggestionResponse(suggestion.getStatus(),
                new MealSuggestionResponse.Current(picked.code(), picked.label()), suggestion.getCandidates());
    }

    private Article authoredArticle(Long articleId, Long meId) {
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        if (!article.isAuthoredBy(meId)) {
            throw new CustomException(ArticleErrorCode.NO_PERMISSION);
        }
        return article;
    }

    private MealSuggestionResponse.Current currentOf(Article article) {
        return mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), article.getAuthor().getId())
                .map(l -> new MealSuggestionResponse.Current(l.getCode(), l.getLabel()))
                .orElse(null);
    }
}
