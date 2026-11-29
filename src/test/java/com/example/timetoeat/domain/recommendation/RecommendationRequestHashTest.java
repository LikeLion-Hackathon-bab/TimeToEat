package com.example.timetoeat.domain.recommendation;

import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.domain.recommendation.service.RecommendationRequestHash;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 같은 조건이면 같은 해시(코드 순서·중복과 무관), 조건 하나라도 다르면 다른 해시(#356). */
class RecommendationRequestHashTest {
    private static String h(int k, RecentMode m, List<String> recent, List<String> ni, String taste) {
        return RecommendationRequestHash.of(k, m, recent, ni, taste);
    }

    @Test
    void sameConditionsGiveSameHashRegardlessOfOrder() {
        String a = h(5, RecentMode.EXCLUDE, List.of("02", "01"), List.of("09", "08"), "t1");
        String b = h(5, RecentMode.EXCLUDE, List.of("01", "02", "01"), List.of("08", "09"), "t1");
        assertEquals(a, b);
        assertTrue(a.matches("[0-9a-f]{64}"), "VARCHAR(64) 에 맞는 SHA-256 16진수");
    }

    @Test
    void eachConditionChangesHash() {
        String base = h(5, RecentMode.EXCLUDE, List.of("01"), List.of("09"), "t1");
        assertNotEquals(base, h(6, RecentMode.EXCLUDE, List.of("01"), List.of("09"), "t1"));
        assertNotEquals(base, h(5, RecentMode.PENALIZE, List.of("01"), List.of("09"), "t1"));
        assertNotEquals(base, h(5, RecentMode.EXCLUDE, List.of("01", "02"), List.of("09"), "t1"));
        assertNotEquals(base, h(5, RecentMode.EXCLUDE, List.of("01"), List.of(), "t1"));
        assertNotEquals(base, h(5, RecentMode.EXCLUDE, List.of("01"), List.of("09"), "t2"), "취향을 바꾸면 캐시 무효");
        // 최근 코드와 관심 없음 코드는 자리가 다르면 다른 요청이다
        assertNotEquals(h(5, RecentMode.EXCLUDE, List.of("01"), List.of(), "t"), h(5, RecentMode.EXCLUDE, List.of(), List.of("01"), "t"));
    }
}
