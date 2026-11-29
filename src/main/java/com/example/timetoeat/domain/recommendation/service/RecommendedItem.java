package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** items_json 한 칸. rank 는 1부터. */
public record RecommendedItem(String code, String label, Double score, List<String> reasons, int rank, boolean recent) {

    public static final String RECENT_REASON = "최근에 먹은 메뉴예요";

    public MenuRecommendationResponse.Item toResponse() {
        return new MenuRecommendationResponse.Item(code, label, score, reasons == null ? List.of() : reasons, recent);
    }

    /**
     * PENALIZE: 최근 먹은 메뉴는 순서를 지킨 채 뒤로 보내고 recent=true, 이유를 하나 더 붙인다.
     * EXCLUDE: 최근 메뉴는 추천 서버에서 이미 빠졌으니 순서 그대로.
     */
    public static List<RecommendedItem> rank(List<MenuRecommendationResponse.Item> items, Collection<String> recentCodes, RecentMode mode) {
        Set<String> recent = mode == RecentMode.PENALIZE ? Set.copyOf(recentCodes) : Set.of();
        List<MenuRecommendationResponse.Item> fresh = new ArrayList<>();
        List<MenuRecommendationResponse.Item> eaten = new ArrayList<>();
        for (var it : items) (it.code() != null && recent.contains(it.code()) ? eaten : fresh).add(it);
        List<RecommendedItem> out = new ArrayList<>();
        for (var it : fresh) out.add(of(it, out.size() + 1, false));
        for (var it : eaten) out.add(of(it, out.size() + 1, true));
        return out;
    }

    private static RecommendedItem of(MenuRecommendationResponse.Item it, int rank, boolean recent) {
        List<String> reasons = new ArrayList<>(it.reasons() == null ? List.of() : it.reasons());
        if (recent && !reasons.contains(RECENT_REASON)) reasons.add(RECENT_REASON);
        return new RecommendedItem(it.code(), it.label(), it.score(), List.copyOf(reasons), rank, recent);
    }
}
