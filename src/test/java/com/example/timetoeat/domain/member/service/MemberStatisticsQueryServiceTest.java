package com.example.timetoeat.domain.member.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemberStatisticsQueryServiceTest {

    @Test
    void topFoodsSortByCountThenLabelAndKeepFive() {
        List<Object[]> rows = List.of(
                new Object[]{"C", "초밥", 2L}, new Object[]{"A", "김밥", 2L}, new Object[]{"B", "라멘", 5L},
                new Object[]{"D", "덮밥", 1L}, new Object[]{"E", "국밥", 1L}, new Object[]{"F", "만두", 1L});
        var top = MemberStatisticsQueryService.topFoods(rows);
        assertEquals(5, top.size());
        assertEquals(List.of("라멘", "김밥", "초밥", "국밥", "덮밥"), top.stream().map(t -> t.label()).toList());
        assertEquals(5L, top.get(0).count());
    }

    @Test
    void hoursFallIntoContractBuckets() {
        List<Object[]> rows = List.of(
                new Object[]{4, 1L}, new Object[]{5, 1L}, new Object[]{10, 1L}, new Object[]{11, 2L},
                new Object[]{15, 1L}, new Object[]{16, 3L}, new Object[]{20, 1L}, new Object[]{21, 1L}, new Object[]{0, 1L});
        var t = MemberStatisticsQueryService.timeOfDay(rows);
        assertEquals(2, t.breakfast());
        assertEquals(3, t.lunch());
        assertEquals(4, t.dinner());
        assertEquals(3, t.lateNight());
    }
}
