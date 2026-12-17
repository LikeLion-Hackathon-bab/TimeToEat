package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.MemberFoodPreference;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.infra.ai.AiFailureReason;
import com.example.timetoeat.infra.ai.RecommendGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 개인 메뉴 추천(SCR-24).
 * <p>추천 서버(recommend-ai)는 회원 DB가 없어 취향 점수를 무작위로 만들고, 이유 문구도 여러 명 투표용("전원 평균 취향 높음")이다.
 * 그래서 후보만 받아 오고, 거르기·줄 세우기·이유 문구는 여기서 회원 데이터로 한다(#362).
 * 거르는 규칙은 투표 후보(Socket menu-candidates.ts)와 같다.
 * <p>기록은 남기지 않는다. 기록·캐시는 RecommendationHistoryService 가 같은 recommend(...) 를 써서 한다(#356).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MenuRecommendationService {

    /** 기획 문서 §8.5: 최근 72시간(3일) 식사 제외 */
    public static final int EXCLUDE_DAYS = 3;
    /** 추천 메뉴의 절반쯤이 반찬이고 알레르기로 더 빠지니 넉넉히 받는다(Socket MENU_RECOMMEND_TOP_K 와 같다) */
    static final int CANDIDATE_POOL = 80;
    /** "많이 먹은 메뉴"를 볼 기간 */
    static final int POPULAR_DAYS = 14;
    /** 몇 명 이상 먹었을 때 이유로 보여 줄지. 한두 명이면 누가 먹었는지 짐작할 수 있어 3명부터 */
    static final int POPULAR_MIN_EATERS = 3;
    /** 화면에 한 번에 보이는 추천 수(Client TOP_K). 이 묶음마다 한 종류는 절반까지만 */
    static final int DIVERSITY_BLOCK = 5;
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // 아침 = 한국 시각 5시부터 10시 전(Client 홈 끼니 문구 mealLabel 과 같다)
    static final int BREAKFAST_FROM_HOUR = 5;
    static final int BREAKFAST_TO_HOUR = 10;

    private final RecommendGateway gateway;
    private final MealLogRepository mealLogRepository;
    private final MemberFoodPreferenceRepository preferenceRepository;
    private final MemberCustomAllergyRepository customAllergyRepository;
    private final MemberCustomFoodRepository customFoodRepository;
    private final MenuProfiles menuProfiles;
    private final Clock clock;

    public static int clampTopK(int topK) {
        return Math.max(1, Math.min(topK, 10));
    }

    public MenuRecommendationResponse recommendForMe(Long meId, int topK) {
        List<String> recent = recentCodes(meId);
        return recommend(meId, clampTopK(topK), recent, EXCLUDE_DAYS, recent);
    }

    /** 추천 서버는 식사 기록을 모른다. 최근 3일 먹은 코드를 여기서 읽는다. */
    public List<String> recentCodes(Long meId) {
        return mealLogRepository.findCodesSince(meId, Instant.now(clock).minus(Duration.ofDays(EXCLUDE_DAYS)));
    }

    /**
     * 후보 받기 → 거르기 → 줄 세우기 → 이유. 추천 서버가 실패하면 메뉴 표 후보로 대신하고 degraded=true(#516).
     * excludeCodes 는 exclude_menus 로 가고 결과에서도 빠진다. excludeDays 0 이면 추천 서버가 최근 식사를 따로 빼지 않는다(PENALIZE).
     * recentCodes = 최근 3일 먹은 코드. 이 메뉴엔 "안 먹은 메뉴" 이유를 붙이지 않는다(PENALIZE 에서 남는다).
     * 트랜잭션을 두지 않는다. 추천 서버를 기다리는 동안 DB 연결을 쥐고 있지 않게 하려고(조회는 각각 짧게 끝난다).
     */
    public MenuRecommendationResponse recommend(Long meId, int k, List<String> excludeCodes, int excludeDays,
                                                Collection<String> recentCodes) {
        Instant now = Instant.now(clock);
        List<String> exclude = excludeCodes == null ? List.of() : excludeCodes;
        // 같은 음식(감자탕·뼈해장국, 이름이 같은 두 코드 등)은 한 메뉴로 본다
        Set<String> recent = menuProfiles.withSameDish(recentCodes);
        Taste taste = loadTaste(meId);

        MenuRecommendationResponse ai;
        boolean degraded = false;
        try {
            ai = gateway.recommendForMember(meId, excludeDays, CANDIDATE_POOL, exclude);
        } catch (RuntimeException e) {
            // 추천 서버는 후보만 준다. 거르기·순위·이유는 여기서 하니 메뉴 표의 식사 메뉴로 대신한다(#516)
            // 예외 메시지에는 추천 서버 내부 주소가 들어 있어 짧은 이유만 남긴다
            log.warn("AI recommend failed, using local candidates member={} reason={}", meId, AiFailureReason.of(e));
            ai = localCandidates(exclude);
            degraded = true;
        }

        Map<String, Long> eaters = countEaters(meId, now.minus(Duration.ofDays(POPULAR_DAYS)));
        List<Ranked> ranked = new ArrayList<>();
        List<MenuRecommendationResponse.Item> candidates = ai.items() == null ? List.of() : ai.items();
        Set<String> seenLabels = new HashSet<>();
        Set<String> seenCodes = new HashSet<>();
        Set<String> excluded = menuProfiles.withSameDish(exclude);
        Set<String> seenDishes = new HashSet<>();
        for (int i = 0; i < candidates.size(); i++) {
            MenuRecommendationResponse.Item item = candidates.get(i);
            if (excluded.contains(item.code())) continue; // 추천 서버가 빼지 않았어도 뺀다
            MenuProfiles.Profile p = menuProfiles.get(item.code());
            if (p != null && !p.meal()) continue; // 반찬·김치·떡·국은 한 끼 추천에서 뺀다
            if (blocked(item, p, taste)) continue;
            if (!seenLabels.add(item.label())) continue; // 이름이 같은 메뉴는 한 번만
            if (!seenDishes.add(menuProfiles.dishOf(item.code()))) continue; // 같은 음식(감자탕·뼈해장국)도 한 번만
            seenCodes.add(item.code());
            ranked.add(new Ranked(item, p, tasteScore(item, p, taste), eaters.getOrDefault(item.code(), 0L), i));
        }
        // 추천 AI 는 원래 메뉴 405개(대부분 한식)만 안다. 새로 더한 일식·양식·중식·아시안 식사 메뉴도 후보에 넣는다.
        // 알레르기 재료를 적어 둔 줄(allergyKnown)만 알레르기를 등록한 회원에게 넣고, 재료가 겹치면 뺀다.
        // 재료를 모르는 줄은 알레르기 등록 회원에게 넣지 않는다(재료 모르는 메뉴를 빼는 규칙과 같다).
        {
            List<MenuProfiles.Extra> extras = new ArrayList<>(menuProfiles.extras());
            Collections.shuffle(extras, java.util.concurrent.ThreadLocalRandom.current());
            int order = candidates.size();
            for (MenuProfiles.Extra e : extras) {
                if (taste.hasAllergy() && !e.allergyKnown()) continue;
                if (excluded.contains(e.code()) || seenCodes.contains(e.code())) continue;
                if (seenDishes.contains(menuProfiles.dishOf(e.code()))) continue;
                MenuRecommendationResponse.Item item = new MenuRecommendationResponse.Item(e.code(), e.label(), null, List.of());
                MenuProfiles.Profile p = e.profile(); // 싫어하는 종류·재료면 뒤로(-2)
                if (blocked(item, p, taste) || !seenLabels.add(e.label())) continue;
                seenDishes.add(menuProfiles.dishOf(e.code()));
                ranked.add(new Ranked(item, p, tasteScore(item, p, taste), eaters.getOrDefault(e.code(), 0L), order++));
            }
        }
        // 취향 점수 → 최근 많이 먹은 회원 수 → 추천 서버 순서
        ranked.sort(Comparator.comparingInt(Ranked::taste).reversed()
                .thenComparing(Comparator.comparingLong(Ranked::eaters).reversed())
                .thenComparingInt(Ranked::order));
        // 다시 추천은 k 를 크게 부르므로(본 메뉴 수만큼 더) 섞는 묶음은 화면 한 번 크기로 둔다
        ranked = forMealTime(ranked, Math.min(k, DIVERSITY_BLOCK), isBreakfast(now));

        boolean ateRecently = !recent.isEmpty();
        List<MenuRecommendationResponse.Item> items = ranked.stream().limit(k)
                .map(r -> new MenuRecommendationResponse.Item(r.item().code(), r.item().label(), r.item().score(),
                        reasons(r, taste, ateRecently && !recent.contains(r.item().code()))))
                .toList();
        return new MenuRecommendationResponse(
                items, ai.excludedCodes(), taste.any() || ateRecently, taste.any(), taste.hasAllergy(), degraded);
    }

    /**
     * 추천 서버 대신 쓸 후보. 메뉴 표의 식사 메뉴(이름을 아는 것)를 무작위로 섞어 CANDIDATE_POOL 개.
     * 추천 서버처럼 순서에 뜻이 없고, 뒤의 거르기·취향 순위·종류 섞기는 똑같이 탄다.
     */
    private MenuRecommendationResponse localCandidates(List<String> exclude) {
        Set<String> skip = new HashSet<>(exclude);
        List<MenuProfiles.Meal> meals = new ArrayList<>(menuProfiles.localMeals());
        Collections.shuffle(meals, java.util.concurrent.ThreadLocalRandom.current());
        List<MenuRecommendationResponse.Item> items = meals.stream()
                .filter(m -> !skip.contains(m.code()))
                .limit(CANDIDATE_POOL)
                .map(m -> new MenuRecommendationResponse.Item(m.code(), m.label(), null, List.of()))
                .toList();
        return new MenuRecommendationResponse(items, new ArrayList<>(exclude));
    }

    /** codes 와 같은 음식 묶음 코드까지 담은 집합(최근 먹은 메뉴·다시 추천에서 본 메뉴를 같은 음식까지 넓힐 때). */
    public Set<String> withSameDish(Collection<String> codes) {
        return menuProfiles.withSameDish(codes);
    }

    /** 같은 음식 묶음 코드들(자기 포함). */
    public List<String> sameDish(String code) {
        return menuProfiles.sameDish(code);
    }

    /** 다시 추천에서 본 메뉴를 건너뛴 뒤 고른 k 개에도 같은 섞기 규칙을 쓴다. */
    public List<MenuRecommendationResponse.Item> diversifyItems(List<MenuRecommendationResponse.Item> items, int k) {
        List<Ranked> ranked = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            MenuRecommendationResponse.Item it = items.get(i);
            String kind = menuProfiles.kindOf(it.code());
            ranked.add(new Ranked(it, kind == null ? null : new MenuProfiles.Profile(1, List.of(kind), List.of()), 0, 0, i));
        }
        return forMealTime(ranked, Math.min(k, DIVERSITY_BLOCK), isBreakfast(Instant.now(clock)))
                .stream().limit(k).map(Ranked::item).toList();
    }

    /** 홈 끼니 문구(5~10시 전 아침)와 같은 경계. 서버 시각대와 상관없이 한국 시각으로 본다. */
    static boolean isBreakfast(Instant now) {
        int hour = now.atZone(SEOUL).getHour();
        return hour >= BREAKFAST_FROM_HOUR && hour < BREAKFAST_TO_HOUR;
    }

    /**
     * 아침이면 치킨·피자·족발 같은 무거운 메뉴를 맨 뒤로 보낸다. 빼지는 않는다:
     * 가벼운 후보가 모자라면(알레르기·싫어하는 것이 많을 때) 무거운 메뉴로 채워 추천이 비지 않게 한다.
     * 점심·저녁·야식은 그대로.
     */
    List<Ranked> forMealTime(List<Ranked> sorted, int block, boolean breakfast) {
        if (!breakfast) return diversify(sorted, block);
        List<Ranked> light = new ArrayList<>(sorted.size());
        List<Ranked> heavy = new ArrayList<>();
        for (Ranked r : sorted) (menuProfiles.heavyForBreakfast(r.item().code()) ? heavy : light).add(r);
        List<Ranked> out = new ArrayList<>(diversify(light, block));
        out.addAll(diversify(heavy, block));
        return out;
    }

    /**
     * 같은 종류가 위쪽을 다 차지하지 않게 섞는다. 앞 k 개 안에서 한 종류는 절반(올림)까지만, 넘친 것은 그 뒤로.
     * 다른 종류 후보가 없으면 같은 종류로 채운다. 한식을 좋아하면 한식이 여전히 가장 많이 나온다.
     */
    static List<Ranked> diversify(List<Ranked> sorted, int k) {
        // k 개씩 묶음마다 같은 규칙을 쓴다. 다시 추천이 앞 묶음을 건너뛰어도 다음 묶음이 섞여 있게.
        int cap = Math.max(1, (k + 1) / 2);
        List<Ranked> out = new ArrayList<>(sorted.size());
        List<Ranked> remaining = new ArrayList<>(sorted);
        while (!remaining.isEmpty()) {
            Map<String, Integer> used = new HashMap<>();
            List<Ranked> block = new ArrayList<>();
            List<Ranked> later = new ArrayList<>();
            for (Ranked r : remaining) {
                String kind = r.kind();
                if (block.size() < k && (kind == null || used.getOrDefault(kind, 0) < cap)) {
                    block.add(r);
                    if (kind != null) used.merge(kind, 1, Integer::sum);
                } else {
                    later.add(r);
                }
            }
            // 다른 종류가 모자라 묶음이 덜 찼으면 남은 것에서 순서대로 채운다
            while (block.size() < k && !later.isEmpty()) block.add(later.remove(0));
            out.addAll(block);
            remaining = later;
        }
        return out;
    }

    /**
     * 사실인 것만 이유로 쓴다. 근거가 없으면 빈 목록. 화면이 첫 이유를 목록 오른쪽에 보여 주니 중요한 것부터 둔다.
     * 싫어하는 종류·재료는 빼지 않고 뒤로 보내므로, 그래도 올라오면 그 사실을 먼저 알린다.
     */
    private static List<String> reasons(Ranked r, Taste taste, boolean notEatenRecently) {
        List<String> out = new ArrayList<>(2);
        boolean disliked = (r.profile() != null && dislikes(r.profile(), taste))
                || nameHas(r.item().label(), taste.customDislikes());
        if (disliked) {
            out.add("싫어하는 음식이 들었을 수 있어요");
        } else if (r.profile() != null
                && r.profile().c().stream().anyMatch(taste.likeLabels()::containsKey)) {
            r.profile().c().stream()
                    .filter(taste.likeLabels()::containsKey)
                    .findFirst()
                    .ifPresent(c -> out.add("좋아하는 " + taste.likeLabels().get(c) + " 메뉴"));
        } else {
            firstIn(r.item().label(), taste.customLikes()).ifPresent(w -> out.add("좋아하는 " + w + " 메뉴"));
        }
        if (r.eaters() >= POPULAR_MIN_EATERS) {
            out.add("최근 2주 " + r.eaters() + "명이 먹은 메뉴");
        }
        // 최근 3일 기록이 있을 때만 의미가 있다(기록이 없으면 모든 메뉴가 '안 먹은 메뉴'다). 먹은 메뉴엔 붙이지 않는다
        if (notEatenRecently && out.size() < 2) {
            out.add("최근 3일 동안 안 먹은 메뉴");
        }
        return out;
    }

    /** 알레르기·못 먹는 재료가 들었거나, 직접 입력한 알레르기 글자가 메뉴 이름에 있으면 뺀다 */
    private static boolean blocked(MenuRecommendationResponse.Item item, MenuProfiles.Profile p, Taste taste) {
        // 재료 정보가 없는 메뉴는 확인할 수 없다. 알레르기를 등록했으면 올리지 않는다(Socket #97 과 같다)
        if (p == null && !taste.allergies().isEmpty()) return true;
        if (p != null && p.a().stream().anyMatch(taste.allergies()::contains)) return true;
        String label = item.label() == null ? "" : item.label();
        return taste.customAllergies().stream().anyMatch(label::contains);
    }

    /**
     * 좋아하는 음식 종류면 +1, 싫어하는 종류·재료면 -2. 싫어하는 메뉴는 빼지 않고 뒤로 보낸다.
     * 직접 입력한 좋아하는/못 먹는 음식은 메뉴 이름에 그 글자가 있으면 같은 점수로 센다(Socket tasteScore 와 같다).
     */
    private static int tasteScore(MenuRecommendationResponse.Item item, MenuProfiles.Profile p, Taste taste) {
        String label = item.label();
        int score = 0;
        if ((p != null && p.c().stream().anyMatch(taste.likeLabels()::containsKey))
                || nameHas(label, taste.customLikes())) score += 1;
        if ((p != null && dislikes(p, taste)) || nameHas(label, taste.customDislikes())) score -= 2;
        return score;
    }

    /** 한 글자 입력("파")은 파스타·파전까지 걸리므로 두 글자 이상만 이름에서 찾는다 */
    static final int MIN_NAME_MATCH = 2;

    private static java.util.Optional<String> firstIn(String label, List<String> words) {
        if (label == null) return java.util.Optional.empty();
        return words.stream().filter(w -> w.length() >= MIN_NAME_MATCH && label.contains(w)).findFirst();
    }

    private static boolean nameHas(String label, List<String> words) {
        return firstIn(label, words).isPresent();
    }

    private static boolean dislikes(MenuProfiles.Profile p, Taste taste) {
        return p.c().stream().anyMatch(taste.dislikes()::contains) || p.a().stream().anyMatch(taste.dislikes()::contains);
    }

    private Taste loadTaste(Long meId) {
        Map<String, String> likes = new LinkedHashMap<>();
        for (MemberFoodPreference p : preferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(meId, PreferenceType.LIKE)) {
            likes.put(p.getFoodCode().getCode(), p.getFoodCode().getLabel());
        }
        Set<String> dislikes = codes(meId, PreferenceType.DISLIKE);
        Set<String> allergies = codes(meId, PreferenceType.ALLERGY);
        List<String> custom = customAllergyRepository.findByMember_IdOrderBySortOrderAscIdAsc(meId).stream()
                .map(MemberCustomAllergy::getLabel)
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .toList();
        return new Taste(likes, dislikes, allergies, custom,
                customFoods(meId, PreferenceType.LIKE), customFoods(meId, PreferenceType.DISLIKE));
    }

    private List<String> customFoods(Long meId, PreferenceType type) {
        return customFoodRepository.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(meId, type).stream()
                .map(MemberCustomFood::getLabel)
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .toList();
    }

    private Set<String> codes(Long meId, PreferenceType type) {
        return preferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(meId, type).stream()
                .map(p -> p.getFoodCode().getCode())
                .collect(Collectors.toSet());
    }

    private Map<String, Long> countEaters(Long meId, Instant since) {
        Map<String, Long> out = new HashMap<>();
        for (Object[] row : mealLogRepository.countEatersSince(meId, since)) {
            if (row[0] != null && row[1] instanceof Number n) out.put(String.valueOf(row[0]), n.longValue());
        }
        return out;
    }

    private record Taste(Map<String, String> likeLabels, Set<String> dislikes, Set<String> allergies, List<String> customAllergies,
                         List<String> customLikes, List<String> customDislikes) {
        boolean hasAllergy() {
            return !allergies.isEmpty() || !customAllergies.isEmpty();
        }

        boolean any() {
            return !likeLabels.isEmpty() || !dislikes.isEmpty() || !allergies.isEmpty() || !customAllergies.isEmpty()
                    || !customLikes.isEmpty() || !customDislikes.isEmpty();
        }
    }

    record Ranked(MenuRecommendationResponse.Item item, MenuProfiles.Profile profile, int taste, long eaters, int order) {
        /** 대표 음식 종류(프로필의 첫 종류). 모르면 null. */
        String kind() {
            return profile == null || profile.c().isEmpty() ? null : profile.c().get(0);
        }
    }

    static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "메뉴 추천 서버에 연결하지 못했어요.");
    }
}
