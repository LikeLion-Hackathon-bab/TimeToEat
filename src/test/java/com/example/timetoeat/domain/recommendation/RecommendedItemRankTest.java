package com.example.timetoeat.domain.recommendation;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse.Item;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.domain.recommendation.service.RecommendedItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** PENALIZE: 최근 먹은 메뉴는 뒤로(서로의 순서는 그대로), recent=true, 이유 추가. EXCLUDE: 그대로. */
class RecommendedItemRankTest {
    private static Item item(String code) {
        return new Item(code, "메뉴" + code, 0.5, List.of("취향"));
    }

    @Test
    void penalizeMovesRecentToBackAndMarksThem() {
        var out = RecommendedItem.rank(List.of(item("A"), item("B"), item("C"), item("D")), List.of("A", "C"), RecentMode.PENALIZE);

        assertEquals(List.of("B", "D", "A", "C"), out.stream().map(RecommendedItem::code).toList());
        assertEquals(List.of(1, 2, 3, 4), out.stream().map(RecommendedItem::rank).toList());
        assertEquals(List.of(false, false, true, true), out.stream().map(RecommendedItem::recent).toList());
        assertEquals(List.of("취향", RecommendedItem.RECENT_REASON), out.get(2).reasons());
        assertEquals(List.of("취향"), out.get(0).reasons());
        assertTrue(out.get(3).toResponse().recent());
    }

    @Test
    void excludeKeepsOrderAndNeverMarksRecent() {
        var out = RecommendedItem.rank(List.of(item("A"), item("B")), List.of("A"), RecentMode.EXCLUDE);
        assertEquals(List.of("A", "B"), out.stream().map(RecommendedItem::code).toList());
        assertFalse(out.get(0).recent());
        assertEquals(List.of("취향"), out.get(0).reasons());
    }

    @Test
    void reasonIsNotAddedTwice() {
        var it = new Item("A", "메뉴A", null, List.of(RecommendedItem.RECENT_REASON));
        assertEquals(List.of(RecommendedItem.RECENT_REASON),
                RecommendedItem.rank(List.of(it), List.of("A"), RecentMode.PENALIZE).get(0).reasons());
    }
}
