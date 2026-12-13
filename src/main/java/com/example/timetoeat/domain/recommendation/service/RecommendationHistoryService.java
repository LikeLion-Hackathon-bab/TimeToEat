package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.preference.service.PreferenceRevision;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.dto.RecommendationDetailResponse;
import com.example.timetoeat.domain.recommendation.dto.RecommendationHistoryItem;
import com.example.timetoeat.domain.recommendation.dto.RecommendationResponse;
import com.example.timetoeat.domain.recommendation.entity.FeedbackType;
import com.example.timetoeat.domain.recommendation.entity.MenuRecommendation;
import com.example.timetoeat.domain.recommendation.entity.MenuRecommendationFeedback;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.domain.recommendation.exception.RecommendationErrorCode;
import com.example.timetoeat.domain.recommendation.repository.MenuRecommendationFeedbackRepository;
import com.example.timetoeat.domain.recommendation.repository.MenuRecommendationRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.util.Sha256;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 추천 기록(#356). 추천 한 번 = menu_recommendation 한 행.
 * 같은 회원·같은 요청 해시는 10분 동안 앞 결과를 다시 주고, 동시 요청은 회원+해시로 한 번만 추천 서버를 부른다.
 * 추천 서버 호출은 트랜잭션 밖에서 한다(DB 연결을 쥔 채 기다리지 않게).
 */
@Slf4j
@Service
public class RecommendationHistoryService {

    static final Duration CACHE_TTL = Duration.ofMinutes(10);
    static final Duration NOT_INTERESTED_TTL = Duration.ofDays(7);
    /** 다시 추천 때 이 시간 안에 보여 준 메뉴(최근 3번)를 뒤로 보낸다. */
    static final Duration SEEN_TTL = Duration.ofMinutes(30);
    private static final int MAX_PAGE_SIZE = 50;
    private static final TypeReference<List<RecommendedItem>> ITEMS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> CODES = new TypeReference<>() {
    };

    private final MenuRecommendationService menus;
    private final MenuRecommendationRepository recommendations;
    private final MenuRecommendationFeedbackRepository feedbacks;
    private final PreferenceRevision preferenceRevision;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final SingleFlight<String, RecommendationResponse> flight = new SingleFlight<>(Duration.ofSeconds(30));

    public RecommendationHistoryService(MenuRecommendationService menus, MenuRecommendationRepository recommendations,
                                        MenuRecommendationFeedbackRepository feedbacks, PreferenceRevision preferenceRevision,
                                        ObjectMapper json, Clock clock, PlatformTransactionManager txManager) {
        this.menus = menus;
        this.recommendations = recommendations;
        this.feedbacks = feedbacks;
        this.preferenceRevision = preferenceRevision;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    public RecommendationResponse recommend(Long meId, int topK, RecentMode recentMode, boolean refresh) {
        int k = MenuRecommendationService.clampTopK(topK);
        RecentMode mode = recentMode == null ? RecentMode.EXCLUDE : recentMode;
        List<String> recent = sorted(menus.recentCodes(meId));
        List<String> notInterested = sorted(feedbacks.findCodesSince(meId, FeedbackType.NOT_INTERESTED, now().minus(NOT_INTERESTED_TTL)));
        // 아침에는 무거운 메뉴를 뒤로 보내 결과가 달라진다. 9시 59분에 받은 추천을 10시에 다시 쓰지 않게 해시에 넣는다
        // (아침이 아닐 때는 예전과 같은 해시)
        String taste = preferenceRevision.of(meId);
        if (MenuRecommendationService.isBreakfast(clock.instant())) taste = (taste == null ? "" : taste) + "|breakfast";
        String hash = RecommendationRequestHash.of(k, mode, recent, notInterested, taste);

        if (!refresh) {
            Optional<RecommendationResponse> hit = cached(meId, hash);
            if (hit.isPresent()) return hit.get();
        }
        try {
            // refresh 는 캐시를 돌려줄 수 있는 일반 요청과 합치지 않는다
            var outcome = flight.run(meId + ":" + hash + (refresh ? ":r" : ""), () -> {
                // 앞 호출이 방금 저장하고 끝났을 수 있다
                if (!refresh) {
                    Optional<RecommendationResponse> hit = cached(meId, hash);
                    if (hit.isPresent()) return hit.get();
                }
                List<MenuRecommendation> shown = refresh ? recentlyShown(meId) : List.of();
                return callAndRecord(meId, k, mode, hash, recent, notInterested, seenCodes(shown),
                        shown.isEmpty() ? null : shown.get(0));
            });
            return outcome.shared() ? outcome.value().asCached() : outcome.value();
        } catch (SingleFlight.WaitTimeoutException e) {
            throw MenuRecommendationService.unavailable();
        }
    }

    private Optional<RecommendationResponse> cached(Long meId, String hash) {
        return recommendations.findFirstByMemberIdAndRequestHashAndCreatedAtGreaterThanEqualOrderByIdDesc(meId, hash, now().minus(CACHE_TTL))
                .map(r -> toResponse(r, true, false, false));
    }

    /** SEEN_TTL 안에 보여 준 추천 최근 3개(새것부터). */
    private List<MenuRecommendation> recentlyShown(Long meId) {
        return recommendations.findTop3ByMemberIdAndCreatedAtGreaterThanEqualOrderByIdDesc(meId, now().minus(SEEN_TTL));
    }

    /** 최근에 보여 준 추천들의 메뉴 코드 → 몇 번째 전 추천에 있었나(0 = 바로 앞). 여러 번이면 가장 최근 것. */
    private Map<String, Integer> seenCodes(List<MenuRecommendation> rows) {
        Map<String, Integer> seen = new HashMap<>();
        for (int age = 0; age < rows.size(); age++) {
            // 같은 음식(감자탕·뼈해장국)도 본 메뉴로 친다. 다시 추천에 이름만 바뀐 같은 음식이 나오지 않게
            for (RecommendedItem it : readItems(rows.get(age))) {
                if (it.code() == null) continue;
                for (String c : menus.sameDish(it.code())) seen.putIfAbsent(c, age);
            }
        }
        return seen;
    }

    /**
     * previous = 다시 추천일 때 SEEN_TTL 안의 바로 앞 추천(없거나 일반 요청이면 null).
     * 다시 추천 결과가 previous 와 메뉴·순서까지 같으면 새 행을 만들지 않고 previous 를 exhausted=true 로 돌려준다(#526).
     */
    private RecommendationResponse callAndRecord(Long meId, int k, RecentMode mode, String hash,
                                                 List<String> recent, List<String> notInterested, Map<String, Integer> seen,
                                                 MenuRecommendation previous) {
        // EXCLUDE: 최근 3일 + 관심 없음을 뺀다. PENALIZE: 관심 없음만 빼고 최근 것은 뒤로 보낸다.
        List<String> exclude = mode == RecentMode.EXCLUDE
                ? Stream.concat(recent.stream(), notInterested.stream()).distinct().toList()
                : notInterested;
        int excludeDays = mode == RecentMode.EXCLUDE ? MenuRecommendationService.EXCLUDE_DAYS : 0;
        // GET /recommendations 와 같은 거르기(알레르기 등)·줄 세우기·이유(#362). 추천 서버가 실패하면 메뉴 표 후보로 대신한다(#516)
        // 다시 추천이면 본 메뉴를 뒤로 보낼 수 있게 후보를 더 받는다(#488)
        int want = seen.isEmpty() ? k : k + seen.size();
        MenuRecommendationResponse answer = menus.recommend(meId, want, exclude, excludeDays, recent);
        List<MenuRecommendationResponse.Item> all = answer.items() == null ? List.of() : answer.items();
        List<MenuRecommendationResponse.Item> ranked = seen.isEmpty() ? preferUnseen(all, seen, k)
                // 본 메뉴를 건너뛰면 섞인 묶음이 흐트러지므로, 고른 뒤 한 번 더 섞는다(#490)
                : menus.diversifyItems(preferUnseen(all, seen, all.size()), k);
        List<String> excluded = answer.excludedCodes() == null ? exclude : answer.excludedCodes();
        // 그다음 PENALIZE 면 고른 k 개 안에서 최근 먹은 메뉴를 뒤로 보낸다
        // 같은 음식을 최근에 먹었으면 그 메뉴도 '최근에 먹은 메뉴'로 본다
        List<RecommendedItem> items = RecommendedItem.rank(ranked, menus.withSameDish(recent), mode);
        boolean degraded = answer.degraded();
        // 후보가 모자라 같은 조건·같은 결과가 또 나왔다. 같은 줄을 기록에 쌓지 않고, 더 보여 줄 메뉴가 없다고 알린다(#526).
        // 대신 추천(degraded)은 메뉴 표에서 무작위로 고른 것이라 "더 없음"이 성립하지 않아 비교하지 않는다
        if (!degraded && previous != null && previous.getRecentMode() == mode
                && (hash.equals(previous.getRequestHash()) || degradedHash(hash).equals(previous.getRequestHash()))
                && codesOf(items).equals(codesOf(readItems(previous)))) {
            return toResponse(previous, false, false, true);
        }
        // 빈 추천도 노출 기록으로 남긴다. 대신 추천(degraded)도 선택·피드백이 이 id 로 오니 행은 남긴다.
        // 다만 요청 해시를 바꿔 저장해 10분 캐시에 걸리지 않게 한다. 다음 요청은 추천 서버를 다시 부른다(#516)
        MenuRecommendation saved = recommendations.save(new MenuRecommendation(meId, degraded ? degradedHash(hash) : hash, mode,
                write(items), write(excluded), answer.personalized(), answer.tasteApplied(), answer.allergyFiltered()));
        return toResponse(saved, false, degraded, false);
    }

    /** 대신 추천 행의 요청 해시. 원래 해시와 겹치지 않는 64자라 캐시 조회(같은 해시)에 걸리지 않는다. */
    static String degradedHash(String hash) {
        return Sha256.hex("degraded|" + hash);
    }

    private static List<String> codesOf(List<RecommendedItem> items) {
        return items.stream().map(RecommendedItem::code).toList();
    }

    /**
     * 안 본 메뉴를 순서대로 먼저, 모자라면 오래전에 본 메뉴부터 채워 k 개.
     * 바로 앞 추천에 있던 메뉴가 가장 뒤라, 후보가 적어도 같은 결과가 연달아 나오지 않는다.
     */
    static List<MenuRecommendationResponse.Item> preferUnseen(List<MenuRecommendationResponse.Item> items, Map<String, Integer> seen, int k) {
        if (seen.isEmpty()) return items.stream().limit(k).toList();
        List<MenuRecommendationResponse.Item> fresh = new ArrayList<>();
        List<MenuRecommendationResponse.Item> old = new ArrayList<>();
        for (var it : items) (it.code() != null && seen.containsKey(it.code()) ? old : fresh).add(it);
        // 정렬은 안정적이라 같은 묶음 안에서는 원래 순서를 지킨다
        old.sort(Comparator.comparingInt((MenuRecommendationResponse.Item it) -> seen.get(it.code())).reversed());
        return Stream.concat(fresh.stream(), old.stream()).limit(k).toList();
    }

    public RecommendationDetailResponse detail(Long meId, Long id) {
        return toDetail(owned(meId, id));
    }

    /** 다시 고르면 바뀐다. 식사 기록(meal_log)은 만들지 않는다. */
    public RecommendationDetailResponse select(Long meId, Long id, String code) {
        tx.executeWithoutResult(s -> {
            MenuRecommendation r = lockedOwned(meId, id);
            RecommendedItem item = itemOf(r, code);
            r.select(item.code(), item.label(), now());
        });
        return detail(meId, id);
    }

    /** 같은 피드백을 다시 보내도 한 행. GOOD·BAD 는 하나만 남는다. 추천 행을 잠가 같은 추천의 피드백을 차례로 처리한다. */
    public RecommendationDetailResponse addFeedback(Long meId, Long id, FeedbackType type, String code) {
        tx.executeWithoutResult(s -> {
            MenuRecommendation r = lockedOwned(meId, id);
            if (type == FeedbackType.NOT_INTERESTED) {
                RecommendedItem item = itemOf(r, code);
                if (feedbacks.findByRecommendationIdAndTypeAndCode(id, type, item.code()).isEmpty()) {
                    feedbacks.save(new MenuRecommendationFeedback(id, meId, type, item.code(), item.label()));
                }
            } else if (feedbacks.findByRecommendationIdAndTypeAndCode(id, type, "").isEmpty()) {
                feedbacks.deleteByRecommendationAndTypes(id, List.of(FeedbackType.GOOD, FeedbackType.BAD));
                feedbacks.save(new MenuRecommendationFeedback(id, meId, type, "", null));
            }
        });
        return detail(meId, id);
    }

    /** 되돌리기. 없는 것을 지워도 성공. */
    public RecommendationDetailResponse removeFeedback(Long meId, Long id, FeedbackType type, String code) {
        tx.executeWithoutResult(s -> {
            lockedOwned(meId, id);
            if (type == FeedbackType.NOT_INTERESTED) {
                if (code == null || code.isBlank()) throw new CustomException(RecommendationErrorCode.INVALID_RECOMMENDATION_ITEM);
                feedbacks.deleteOne(id, type, code.trim());
            } else {
                feedbacks.deleteOne(id, type, "");
            }
        });
        return detail(meId, id);
    }

    public Page<RecommendationHistoryItem> history(Long meId, int page, int size) {
        var rows = recommendations.findByMemberIdOrderByCreatedAtDescIdDesc(meId,
                PageRequest.of(Math.max(page, 0), Math.max(1, Math.min(size, MAX_PAGE_SIZE))));
        Map<Long, FeedbackType> ratings = rows.isEmpty() ? Map.of()
                : feedbacks.findByRecommendationIdInAndTypeIn(rows.map(MenuRecommendation::getId).toList(),
                        List.of(FeedbackType.GOOD, FeedbackType.BAD)).stream()
                .collect(Collectors.toMap(MenuRecommendationFeedback::getRecommendationId, MenuRecommendationFeedback::getType,
                        (a, b) -> b));
        return rows.map(r -> {
            List<RecommendedItem> items = readItems(r);
            return new RecommendationHistoryItem(r.getId(), r.getCreatedAt(), r.getRecentMode(),
                    items.isEmpty() ? null : items.get(0).label(), items.size(),
                    r.getSelectedCode() == null ? null : new RecommendationHistoryItem.SelectedMenu(r.getSelectedCode(), r.getSelectedLabel()),
                    ratings.get(r.getId()), r.isPersonalized(), r.isTasteApplied(), r.isAllergyFiltered());
        });
    }

    private MenuRecommendation owned(Long meId, Long id) {
        return recommendations.findByIdAndMemberId(id, meId)
                .orElseThrow(() -> new CustomException(RecommendationErrorCode.RECOMMENDATION_NOT_FOUND));
    }

    private MenuRecommendation lockedOwned(Long meId, Long id) {
        return recommendations.findForUpdateByIdAndMemberId(id, meId)
                .orElseThrow(() -> new CustomException(RecommendationErrorCode.RECOMMENDATION_NOT_FOUND));
    }

    private RecommendedItem itemOf(MenuRecommendation r, String code) {
        String c = code == null ? "" : code.trim();
        return readItems(r).stream().filter(i -> c.equals(i.code())).findFirst()
                .orElseThrow(() -> new CustomException(RecommendationErrorCode.INVALID_RECOMMENDATION_ITEM));
    }

    private RecommendationResponse toResponse(MenuRecommendation r, boolean cached, boolean degraded, boolean exhausted) {
        return new RecommendationResponse(r.getId(), r.getRecentMode(), cached, r.getCreatedAt(),
                readItems(r).stream().map(RecommendedItem::toResponse).toList(), readCodes(r),
                r.isPersonalized(), r.isTasteApplied(), r.isAllergyFiltered(), degraded, exhausted);
    }

    private RecommendationDetailResponse toDetail(MenuRecommendation r) {
        List<MenuRecommendationFeedback> fb = feedbacks.findByRecommendationIdOrderByIdAsc(r.getId());
        List<String> notInterested = fb.stream().filter(f -> f.getType() == FeedbackType.NOT_INTERESTED)
                .map(MenuRecommendationFeedback::getCode).toList();
        FeedbackType rating = fb.stream().map(MenuRecommendationFeedback::getType).filter(FeedbackType::isRating)
                .reduce((a, b) -> b).orElse(null);
        var selected = r.getSelectedCode() == null ? null
                : new RecommendationDetailResponse.Selected(r.getSelectedCode(), r.getSelectedLabel(), r.getSelectedAt());
        return new RecommendationDetailResponse(r.getId(), r.getRecentMode(), false, r.getCreatedAt(),
                readItems(r).stream().map(RecommendedItem::toResponse).toList(), readCodes(r),
                selected, new RecommendationDetailResponse.Feedback(notInterested, rating),
                r.isPersonalized(), r.isTasteApplied(), r.isAllergyFiltered());
    }

    private List<RecommendedItem> readItems(MenuRecommendation r) {
        return read(r.getItemsJson(), ITEMS);
    }

    private List<String> readCodes(MenuRecommendation r) {
        return read(r.getExcludedCodesJson(), CODES);
    }

    private <T> List<T> read(String value, TypeReference<List<T>> type) {
        try {
            return value == null || value.isBlank() ? List.of() : json.readValue(value, type);
        } catch (JacksonException e) {
            throw new IllegalStateException("menu_recommendation json", e);
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException("menu_recommendation json", e);
        }
    }

    /** created_at 은 JPA auditing(시스템 시간대 LocalDateTime.now())이 채우므로 같은 시간대로 맞춘다. */
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneId.systemDefault());
    }

    private static List<String> sorted(Collection<String> codes) {
        return codes == null ? List.of() : codes.stream().filter(Objects::nonNull).distinct().sorted().toList();
    }
}
