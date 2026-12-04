package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse.Item;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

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
        assertEquals(List.of("A", "B", "C"), codes(RecommendationHistoryService.preferUnseen(ITEMS, Set.of(), 3)));
    }

    @Test
    void seenGoesBehindUnseen() {
        assertEquals(List.of("D", "E", "F"), codes(RecommendationHistoryService.preferUnseen(ITEMS, Set.of("A", "B", "C"), 3)));
    }

    @Test
    void fillsWithSeenWhenNotEnough() {
        assertEquals(List.of("E", "F", "A", "B"),
                codes(RecommendationHistoryService.preferUnseen(ITEMS, Set.of("A", "B", "C", "D"), 4)));
    }
}
