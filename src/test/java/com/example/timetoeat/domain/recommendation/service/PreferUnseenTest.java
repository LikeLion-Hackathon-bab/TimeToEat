package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse.Item;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 다시 추천(#488): 방금 본 메뉴는 뒤로, 모자라면 본 메뉴로 채운다. */
class PreferUnseenTest {
    private static Item item(String code) {
        return new Item(code, "메뉴" + code, 0.5, List.of());
    }

    private static List<String> codes(List<Item> items) {
        return items.stream().map(Item::code).toList();
    }

    private static final List<Item> ITEMS = List.of(item("A"), item("B"), item("C"), item("D"), item("E"), item("F"));

    @Test
    void noSeenKeepsOrder() {
        assertEquals(List.of("A", "B", "C"), codes(RecommendationHistoryService.preferUnseen(ITEMS, Map.of(), 3)));
    }

    @Test
    void seenGoesBehindUnseen() {
        assertEquals(List.of("D", "E", "F"), codes(RecommendationHistoryService.preferUnseen(ITEMS, Map.of("A", 0, "B", 0, "C", 0), 3)));
    }

    @Test
    void fillsWithSeenWhenNotEnough() {
        assertEquals(List.of("E", "F", "A", "B"),
                codes(RecommendationHistoryService.preferUnseen(ITEMS, Map.of("A", 0, "B", 0, "C", 0, "D", 0), 4)));
    }

    @Test
    void olderSeenComesBeforeJustSeen() {
        // 후보 7개, k=5: 1회 ABCDE(지금 1번 전) → 2회 FGABC(바로 앞). 3회는 바로 앞에 없던 D,E 가 먼저.
        var items = List.of(item("A"), item("B"), item("C"), item("D"), item("E"), item("F"), item("G"));
        var seen = Map.of("F", 0, "G", 0, "A", 0, "B", 0, "C", 0, "D", 1, "E", 1);
        assertEquals(List.of("D", "E", "A", "B", "C"),
                codes(RecommendationHistoryService.preferUnseen(items, seen, 5)));
    }
}
