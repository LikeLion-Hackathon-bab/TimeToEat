package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.FoodItem;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.ai.MealExtraCandidate;
import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.dto.response.MealSuggestionResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealAnalysisStatus;
import com.example.timetoeat.domain.article.entity.MealExtra;
import com.example.timetoeat.domain.article.entity.MealSuggestion;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.MealExtraRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.MealSuggestionRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 사진 인식 상위 후보와 인식 작업 상태를 남기고, 글쓴이가 후보나 메뉴 목록에서 하나를 고르거나
 * 모두 아니라고 하게 한다. 글쓴이가 고른 뒤에는 늦게 온 인식 결과가 기록을 바꾸지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class MealSuggestionService {

    /**
     * 이보다 신뢰도가 낮은 후보는 저장하지 않는다. 음식이 아닌 사진에도 인식 서버가 0.0 근처 후보 3개를 줄 때가 있다.
     * 걸러서 남는 게 없으면 후보 없이 인식만 끝난 것으로 둔다(글쓴이는 메뉴 목록에서 직접 고를 수 있다).
     */
    static final double MIN_CANDIDATE_CONFIDENCE = 0.02; // 인식 서버(food-clip)의 하한과 같게 둔다

    /**
     * 인식이 이보다 오래 PENDING·PROCESSING 에 머물면 실패로 보여 준다. 서버가 재시작돼 예약된 재시도가 사라지는 등
     * 상태를 쓰지 못한 채 끝난 작업이 영원히 "찾는 중"으로 남지 않게 한다. 재시도(5초·30초)와 큐 지연을 넉넉히 넘는 값.
     */
    static final Duration STALE_ANALYSIS = Duration.ofMinutes(10);

    /** 같이 먹은 메뉴와 그 후보의 최대 수. */
    public static final int MAX_EXTRAS = 5;

    private final ArticleRepository articleRepository;
    private final MealSuggestionRepository suggestionRepository;
    private final MealLogRepository mealLogRepository;
    private final ArticleAiCommandService mealLogService;
    private final MenuCatalog menuCatalog;
    private final ArticleAccess articleAccess;
    private final MealExtraRepository mealExtraRepository;
    private final MealExtraKinds mealExtraKinds;

    /**
     * 추론 결과를 한 트랜잭션에 저장한다: 후보 + 작업 상태 SUCCEEDED + decided 가 있으면 식사 기록.
     * 먼저 이 글의 후보 행을 잠가, 글쓴이의 고르기(choose)와 섞이지 않게 한다.
     * 글쓴이가 이미 고르거나 거절했으면 후보도 식사 기록도 바꾸지 않고 작업 상태만 SUCCEEDED 로 둔다.
     * 처음 저장이 동시에 겹치면 유일 키 위반(DataIntegrityViolationException)이 난다. 호출부가 한 번 더 부르면 된다.
     *
     * @return 후보나 식사 기록을 바꿨으면 true
     */
    // 읽기 확정(READ COMMITTED): 후보 행이 없을 때 아래 글 조회가 잠금 전 평범한 조회라, 반복 읽기면 그 시점 스냅숏으로
    // 태그 상태를 봐서 그사이 수락된 사람 기록을 빠뜨린다(#350). 호출부(FoodInferenceRunner)는 바깥 트랜잭션이 없다.
    // 자기 호출은 설정이 넘어가지 않으므로 두 메서드 모두에 둔다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean saveInference(Long articleId, InferenceResultDto result) {
        return saveInference(articleId, null, result);
    }

    /**
     * imageUrl 은 인식한 사진 주소. 그사이 글쓴이가 사진을 바꿨으면(#423) 옛 사진 결과라 아무것도 바꾸지 않는다.
     * null 이면 비교하지 않는다.
     * 읽기 확정은 이 메서드에 둔다. 인식 작업(FoodInferenceRunner)이 이것을 바로 부른다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean saveInference(Long articleId, String imageUrl, InferenceResultDto result) {
        Optional<MealSuggestion> existing = suggestionRepository.lockByArticleId(articleId);
        if (isStalePhoto(articleId, imageUrl)) return false;
        if (existing.isPresent() && existing.get().isSettledByAuthor()) {
            MealSuggestion settled = existing.get();
            // 글쓴이가 먼저 고른 뒤 인식이 끝났다. 대표는 그대로 두고, 같이 먹은 메뉴 후보만 (비어 있으면) 채운다
            settled.refreshExtraCandidates(extraCandidatesOf(result, settled.getChosenCode()));
            settled.moveAnalysis(MealAnalysisStatus.SUCCEEDED);
            return false;
        }
        List<FoodCandidate> candidates = sameDishOnce(result.getCandidates() == null ? List.of() : result.getCandidates().stream()
                .filter(c -> c.confidence() >= MIN_CANDIDATE_CONFIDENCE)
                .toList());
        List<MealExtraCandidate> extraCandidates = extraCandidatesOf(result, result.isFood() ? result.getCode() : null);
        if (existing.isPresent()) {
            existing.get().refreshCandidates(candidates);
            existing.get().recordModelVersion(result.getModelVersion());
            existing.get().refreshExtraCandidates(extraCandidates);
            existing.get().moveAnalysis(MealAnalysisStatus.SUCCEEDED);
        } else {
            Article article = articleRepository.findById(articleId)
                    .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
            MealSuggestion created = MealSuggestion.pending(article, candidates, extraCandidates);
            created.recordModelVersion(result.getModelVersion());
            suggestionRepository.saveAndFlush(created);
        }
        boolean saved = !candidates.isEmpty();
        if (result.isFood()) {
            mealLogService.upsertInferredMealLog(articleId, AiInferenceUpsertRequest.from(result));
            saved = true;
        }
        return saved;
    }

    /**
     * 인식 작업 상태를 남긴다(PENDING·PROCESSING·FAILED·SKIPPED). 행이 없으면 만든다.
     * 글이 그 사이 지워졌으면 아무것도 하지 않는다. 이미 SUCCEEDED 면 되돌리지 않는다.
     * 처음 행을 넣다 겹치면 유일 키 위반이 난다. 호출부가 한 번 더 부르면 된다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void markAnalysis(Long articleId, MealAnalysisStatus next) {
        markAnalysis(articleId, null, next);
    }

    /** imageUrl 이 지금 글 사진과 다르면(옛 사진 작업) 상태를 바꾸지 않는다. null 이면 비교하지 않는다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void markAnalysis(Long articleId, String imageUrl, MealAnalysisStatus next) {
        Optional<MealSuggestion> existing = suggestionRepository.lockByArticleId(articleId);
        if (isStalePhoto(articleId, imageUrl)) return;
        if (existing.isPresent()) {
            existing.get().moveAnalysis(next);
            return;
        }
        articleRepository.findById(articleId)
                .ifPresent(article -> suggestionRepository.saveAndFlush(MealSuggestion.analyzing(article, next)));
    }

    /** 글쓴이만 본다. 인식 기록도 선택도 없는 글(예전 글, 인식 꺼짐)은 빈 값(204). */
    @Transactional(readOnly = true)
    public Optional<MealSuggestionResponse> get(Long articleId, Long meId) {
        Article article = authoredArticle(articleId, meId);
        return suggestionRepository.findByArticle_Id(articleId)
                .map(s -> {
                    MealSuggestionResponse.Current current = currentOf(article);
                    return new MealSuggestionResponse(s.getStatus(), visibleAnalysis(s), s.getRevision(),
                            current, s.getCandidates(), extrasOf(articleId, current), extraCandidatesOf(s, current));
                });
    }

    /**
     * code 가 후보에 있거나 메뉴 목록에 있으면 글쓴이·태그된 사용자 기록을 그 메뉴로 맞추고 CONFIRMED.
     * code 가 null 이면 이 글의 기록을 모두 지우고 DISMISSED. 이미 고른 뒤에도 다시 고를 수 있다.
     * 후보 행이 없는 글(인식 실패 전 예전 글, 인식 꺼짐)도 직접 고를 수 있다.
     * expectedRevision 을 주면, 그 사이 다른 기기에서 바꿨을 때 409 로 알린다.
     */
    public MealSuggestionResponse choose(Long articleId, Long meId, String code, Integer expectedRevision) {
        return choose(articleId, meId, code, null, expectedRevision);
    }

    /**
     * customName 은 목록에 없어 글쓴이가 직접 적은 이름(#454). 다듬은 이름이 목록 이름이나 다른 이름과 같으면 그 목록 메뉴로,
     * 아니면 직접 적은 메뉴 코드(U…)로 기록한다. 직접 적은 메뉴는 추천·투표 후보가 아니다.
     */
    public MealSuggestionResponse choose(Long articleId, Long meId, String code, String customName,
                                         Integer expectedRevision) {
        if (code != null && customName != null) {
            throw new CustomException(ArticleErrorCode.INVALID_MEAL_CANDIDATE);
        }
        // 잠그기 전에 이름부터 본다. 잘못된 이름으로 행을 잠그거나 만들지 않게
        CustomPick custom = customName == null ? null : customPick(customName);
        // 첫 문장으로 잠근다. 같은 글에 PUT 두 개가 겹쳐도 차례로 돌아 meal_log 를 두 번 넣지 않는다
        Optional<MealSuggestion> locked = suggestionRepository.lockByArticleId(articleId);
        // 그다음 글 행을 잠근다(후보 → 글 순서, 추론 저장과 같음). 태그 수락도 글 행을 잠가서
        // 메뉴 고르기와 수락이 겹쳐도 수락한 사람 기록이 옛 메뉴로 남지 않는다(#350).
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        // 숨긴 글은 글쓴이도 메뉴를 바꾸지 못한다(ARTICLE_HIDDEN). 글 행을 잠근 뒤라 그사이 숨긴 것도 본다
        articleAccess.requireAuthorCanChange(meId, article);
        int revisionNow = locked.map(MealSuggestion::getRevision).orElse(0);
        if (expectedRevision != null && expectedRevision != revisionNow) {
            throw new CustomException(ArticleErrorCode.MEAL_SUGGESTION_CONFLICT);
        }

        if (custom != null) {
            MealSuggestion suggestion = locked.orElseGet(() -> newManualRow(article));
            mealLogService.confirmMealLog(article, custom.code(), custom.label());
            mealExtraRepository.deleteByArticleIdAndCode(articleId, custom.code());
            suggestion.confirm(custom.code());
            return responseOf(suggestion, new MealSuggestionResponse.Current(custom.code(), custom.label()));
        }

        if (code == null) {
            MealSuggestion suggestion = locked.orElseGet(() -> newManualRow(article));
            mealLogService.deleteMealLogs(articleId);
            // 대표가 없으면 같이 먹은 메뉴도 기록으로 남기지 않는다
            mealExtraRepository.deleteByArticleId(articleId);
            suggestion.dismiss();
            return responseOf(suggestion, null);
        }

        // 이름은 서버 메뉴 목록에서 꺼낸다. 목록에 없으면(인식 서버만 아는 코드) 후보의 이름을 쓴다
        String label = menuCatalog.labelOf(code)
                .or(() -> locked.flatMap(s -> s.findCandidate(code)).map(FoodCandidate::label))
                .orElseThrow(() -> new CustomException(ArticleErrorCode.INVALID_MEAL_CANDIDATE));
        MealSuggestion suggestion = locked.orElseGet(() -> newManualRow(article));
        mealLogService.confirmMealLog(article, code, label);
        // 같이 먹은 메뉴에 있던 코드를 대표로 올렸으면 같이 먹은 메뉴에서는 뺀다
        mealExtraRepository.deleteByArticleIdAndCode(articleId, code);
        suggestion.confirm(code);
        return responseOf(suggestion, new MealSuggestionResponse.Current(code, label));
    }

    private record CustomPick(String code, String label) {
    }

    /** 직접 적은 이름을 다듬어 목록 메뉴나 직접 적은 메뉴 코드로 바꾼다. 받을 수 없는 이름이면 400. */
    private CustomPick customPick(String raw) {
        String name = MenuName.display(raw)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.INVALID_CUSTOM_MENU_NAME));
        return menuCatalog.codeOfName(name)
                .map(c -> new CustomPick(c, menuCatalog.labelOf(c).orElseThrow()))
                .orElseGet(() -> new CustomPick(MenuName.customCode(name), name));
    }

    /**
     * 인식한 사진이 지금 글 사진과 다른가. 후보 행을 잠근 뒤에 부른다. 사진 바꾸기(ArticleEditService)도
     * 후보 행을 먼저 잠그므로, 잠근 뒤 읽는 글 사진은 바꾸기 전이거나 바꾼 뒤 둘 중 하나로 확정돼 있다.
     * 글이 지워졌으면 false(그 뒤 처리가 알아서 404·무시한다).
     */
    private boolean isStalePhoto(Long articleId, String imageUrl) {
        if (imageUrl == null) return false;
        return articleRepository.findImageUrlById(articleId)
                .map(current -> !current.equals(imageUrl))
                .orElse(false);
    }

    /** 예전 글처럼 후보 행이 없으면 만든다. 동시에 둘이 만들면 유일 키 위반이 나고, 컨트롤러가 한 번 더 부른다. */
    private MealSuggestion newManualRow(Article article) {
        return suggestionRepository.saveAndFlush(MealSuggestion.manual(article));
    }

    /** 오래된 PENDING·PROCESSING 은 FAILED 로 보인다(저장값은 그대로, 늦게 성공하면 SUCCEEDED). */
    private MealAnalysisStatus visibleAnalysis(MealSuggestion s) {
        MealAnalysisStatus a = s.getAnalysisStatus();
        if (a != MealAnalysisStatus.PENDING && a != MealAnalysisStatus.PROCESSING) return a;
        LocalDateTime since = s.getUpdatedAt() != null ? s.getUpdatedAt() : s.getCreatedAt();
        // created_at·updated_at 은 JPA 감사가 JVM 기본 시간대로 쓴다. 같은 기준(LocalDateTime.now())으로 비교한다
        if (since != null && since.isBefore(LocalDateTime.now().minus(STALE_ANALYSIS))) return MealAnalysisStatus.FAILED;
        return a;
    }

    private MealSuggestionResponse responseOf(MealSuggestion s, MealSuggestionResponse.Current current) {
        Long articleId = s.getArticle().getId();
        return new MealSuggestionResponse(s.getStatus(), s.getAnalysisStatus(), s.getRevision(), current, s.getCandidates(),
                extrasOf(articleId, current), extraCandidatesOf(s, current));
    }

    /** 저장된 같이 먹은 메뉴. 대표가 없으면 빈 목록, 대표와 같은 코드는 뺀다. */
    private List<MealSuggestionResponse.Extra> extrasOf(Long articleId, MealSuggestionResponse.Current current) {
        if (current == null) return List.of();
        return mealExtraRepository.findByArticle_IdOrderByIdAsc(articleId).stream()
                .filter(e -> !e.getCode().equals(current.code()))
                .map(e -> new MealSuggestionResponse.Extra(e.getCode(), e.getLabel(), e.getKind()))
                .toList();
    }

    /**
     * 같은 음식 묶음(menu/same-dish.tsv)의 후보는 신뢰도가 가장 높은 하나만 남긴다. 인식 서버가 신뢰도 순으로 주므로
     * 앞의 것을 남긴다. 점수는 더하지 않는다(묶음 점수 합산은 평가에서 나아지지 않아 쓰지 않았다). decided 는 인식 서버 값 그대로다.
     * 사람이 고르는 메뉴 목록은 그대로라 묶인 다른 이름도 직접 고를 수 있다.
     */
    private List<FoodCandidate> sameDishOnce(List<FoodCandidate> candidates) {
        Set<String> seen = new LinkedHashSet<>();
        List<FoodCandidate> out = new ArrayList<>();
        for (FoodCandidate c : candidates) {
            if (seen.add(mealExtraKinds.dishOf(c.code()))) out.add(c);
        }
        return List.copyOf(out);
    }

    private static List<MealExtraCandidate> extraCandidatesOf(MealSuggestion s, MealSuggestionResponse.Current current) {
        if (current == null) return s.getExtraCandidates();
        return s.getExtraCandidates().stream().filter(c -> !c.code().equals(current.code())).toList();
    }

    /**
     * 인식 결과 items 에서 같이 먹었을 수 있는 메뉴 후보를 만든다. 대표 코드(mainCode)와 같은 것, 신뢰도가 너무 낮은 것은 뺀다.
     * 종류(MAIN·SIDE)는 메뉴 표로 정하고, 이름은 서버 메뉴 목록에 있으면 그것을 쓴다. 최대 MAX_EXTRAS 개.
     */
    private List<MealExtraCandidate> extraCandidatesOf(InferenceResultDto result, String mainCode) {
        List<FoodItem> items = result.getItems() == null ? List.of() : result.getItems();
        Map<String, MealExtraCandidate> byCode = new LinkedHashMap<>();
        for (FoodItem item : items) {
            if (item == null || !InferenceResultDto.isFoodCode(item.code())) continue;
            if (item.code().equals(mainCode) || item.confidence() < MIN_CANDIDATE_CONFIDENCE) continue;
            if (byCode.containsKey(item.code())) continue;
            // 대표와 같은 음식(냉모밀·메밀국수 등)이거나 이미 넣은 후보와 같은 음식이면 뺀다
            String dish = mealExtraKinds.dishOf(item.code());
            if (mainCode != null && dish.equals(mealExtraKinds.dishOf(mainCode))) continue;
            if (byCode.keySet().stream().anyMatch(c -> mealExtraKinds.dishOf(c).equals(dish))) continue;
            String label = menuCatalog.labelOf(item.code()).orElse(item.label());
            double confidence = Math.round(item.confidence() * 10_000) / 10_000.0; // 열 길이(1000자)를 아끼려고 넷째 자리까지
            byCode.put(item.code(), new MealExtraCandidate(item.code(), label, confidence, mealExtraKinds.of(item.code())));
            if (byCode.size() >= MAX_EXTRAS) break;
        }
        return List.copyOf(byCode.values());
    }

    /**
     * 같이 먹은 메뉴 목록을 통째로 바꾼다(최대 5개, 빈 목록이면 모두 뺀다). 글쓴이만, 대표 메뉴가 정해진 뒤에만 된다.
     * 잠금 순서는 choose 와 같다(후보 행 → 글 행). expectedRevision 을 주면 그 사이 다른 곳에서 바꿨을 때 409.
     * 코드는 서버 메뉴 목록이나 이 글의 인식 후보에 있어야 하고, 대표와 같은 코드는 받지 않는다(400).
     * 종류(MAIN·SIDE)와 이름은 서버가 정한다. 바뀐 것이 있을 때만 revision 을 올린다(같은 요청을 다시 보내도 결과가 같다).
     */
    public MealSuggestionResponse setExtras(Long articleId, Long meId, List<String> codes, Integer expectedRevision) {
        Set<String> wanted = new LinkedHashSet<>();
        for (String raw : codes == null ? List.<String>of() : codes) {
            String code = raw == null ? "" : raw.trim();
            if (code.isEmpty()) throw new CustomException(ArticleErrorCode.INVALID_MEAL_CANDIDATE);
            wanted.add(code);
        }
        if (wanted.size() > MAX_EXTRAS) throw new CustomException(ArticleErrorCode.INVALID_MEAL_CANDIDATE);

        Optional<MealSuggestion> locked = suggestionRepository.lockByArticleId(articleId);
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireAuthorCanChange(meId, article);
        int revisionNow = locked.map(MealSuggestion::getRevision).orElse(0);
        if (expectedRevision != null && expectedRevision != revisionNow) {
            throw new CustomException(ArticleErrorCode.MEAL_SUGGESTION_CONFLICT);
        }
        MealSuggestionResponse.Current current = currentOf(article);
        if (current == null) throw new CustomException(ArticleErrorCode.MEAL_EXTRA_NO_MAIN);

        Map<String, String> labels = new LinkedHashMap<>();
        for (String code : wanted) {
            if (code.equals(current.code())) throw new CustomException(ArticleErrorCode.MEAL_EXTRA_SAME_AS_MAIN);
            String label = menuCatalog.labelOf(code)
                    .or(() -> locked.flatMap(s -> s.findExtraCandidate(code)).map(MealExtraCandidate::label))
                    .or(() -> locked.flatMap(s -> s.findCandidate(code)).map(FoodCandidate::label))
                    .orElseThrow(() -> new CustomException(ArticleErrorCode.INVALID_MEAL_CANDIDATE));
            labels.put(code, label);
        }

        MealSuggestion suggestion = locked.orElseGet(() -> newManualRow(article));
        List<MealExtra> existing = mealExtraRepository.findByArticle_IdOrderByIdAsc(articleId);
        List<MealExtra> removed = new ArrayList<>();
        Set<String> kept = new LinkedHashSet<>();
        for (MealExtra e : existing) {
            if (labels.containsKey(e.getCode())) kept.add(e.getCode());
            else removed.add(e);
        }
        List<MealExtra> added = new ArrayList<>();
        labels.forEach((code, label) -> {
            if (!kept.contains(code)) added.add(new MealExtra(article, code, label, mealExtraKinds.of(code)));
        });
        if (!removed.isEmpty() || !added.isEmpty()) {
            // 지우기를 먼저 내보낸다. 같은 코드를 지웠다 넣는 일은 없지만 유일 키 순서에 기대지 않게 한다
            mealExtraRepository.deleteAllInBatch(removed);
            mealExtraRepository.saveAll(added);
            suggestion.markExtrasChanged();
        }
        return responseOf(suggestion, current);
    }

    private Article authoredArticle(Long articleId, Long meId) {
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireAuthor(meId, article); // 볼 수 없는 글(숨긴 글 포함)은 404, 보이는 남의 글은 403
        return article;
    }

    private MealSuggestionResponse.Current currentOf(Article article) {
        return mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), article.getAuthor().getId())
                .map(l -> new MealSuggestionResponse.Current(l.getCode(), l.getLabel()))
                .orElse(null);
    }
}
